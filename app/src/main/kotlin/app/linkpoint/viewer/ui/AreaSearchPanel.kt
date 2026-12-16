package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.DropdownMenu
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AreaSearchEngine
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.AreaSearchQuery
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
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
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.floor

internal const val AREA_SEARCH_DEBOUNCE_MS = 150L
internal const val AREA_SEARCH_FALLBACK_POLL_MS = 3_000L
internal val DEFAULT_AREA_SEARCH_REFERENCE_POS = Vec3(128f, 128f, 30f)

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
@Composable
fun AreaSearchPanel(
    host: ViewerHost,
    modifier: Modifier = Modifier,
    onFocusTarget: (CameraFocusTarget) -> Unit = { host.focusCameraTarget.value = it },
    onClose: (() -> Unit)? = null,
) {
    val session = host.session
    val activeBeacon by host.activeBeacon.collectAsState()
    val knownNames by session.knownNames.collectAsState()
    val isSeated by session.isSeated.collectAsState()
    val subViewSelections by host.subViews.activeSubViews.collectAsState()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_OBJECTS] ?: "nearby"
    val showInlineInspect = onClose == null && activeSubView == "inspect"
    var resolvingCount by remember { mutableIntStateOf(0) }
    var sitStandStatus by remember { mutableStateOf<String?>(null) }
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    var detailsHit by remember { mutableStateOf<PickHit?>(null) }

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

    var queryText by remember { mutableStateOf("") }
    var includeObjects by remember { mutableStateOf(true) }
    var includeAvatars by remember { mutableStateOf(true) }
    var onlyScripted by remember { mutableStateOf(false) }
    var onlyHoverText by remember { mutableStateOf(false) }
    var onlyLights by remember { mutableStateOf(false) }
    var freezeOrder by rememberSaveable { mutableStateOf(false) }
    var listHasFocus by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val refPos by rememberQuantizedAgentPosition(session.agentPosition)
    val structuralRevision by session.scene.structuralRevision.collectAsState()
    var observedSceneVersion by remember { mutableLongStateOf(session.scene.version) }
    var sceneVersionTick by remember { mutableIntStateOf(0) }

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

    val debouncedQueryText by rememberDebouncedValue(queryText, AREA_SEARCH_DEBOUNCE_MS)
    val debouncedKnownNames by rememberDebouncedValue(knownNames, AREA_SEARCH_DEBOUNCE_MS)

    val results by produceState<List<AreaSearchItem>>(
        initialValue = emptyList(),
        keys = arrayOf(
            debouncedQueryText,
            includeObjects,
            includeAvatars,
            onlyScripted,
            onlyHoverText,
            onlyLights,
            refPos,
            structuralRevision,
            sceneVersionTick,
            debouncedKnownNames,
        ),
    ) {
        observedSceneVersion = session.scene.version
        value = withContext(Dispatchers.Default) {
            AreaSearchEngine.search(
                scene = session.scene,
                referencePos = refPos,
                query = AreaSearchQuery(
                    text = debouncedQueryText,
                    includeObjects = includeObjects,
                    includeAvatars = includeAvatars,
                    onlyScripted = onlyScripted,
                    onlyWithHoverText = onlyHoverText,
                    onlyLights = onlyLights,
                ),
                nameLookup = { session.knownName(it) },
            )
        }
    }

    val isOrderFrozen = freezeOrder || listHasFocus || listState.isScrollInProgress
    val displayedResults = rememberFrozenOrderList(
        items = results,
        frozen = isOrderFrozen,
        keySelector = { it.localId },
    )
    val seatedObjectLocalId = remember(isSeated, structuralRevision, sceneVersionTick, results) {
        resolveSeatedObjectLocalId(session.scene, session.selfId, isSeated)
    }

    ThemedToolPanel(
        title = if (showInlineInspect) "Object Inspector" else "Area Search",
        subtitle = if (showInlineInspect) {
            detailsHit?.let { hit ->
                resolveObjectDisplayName(hit.obj, session.objectPropertiesFor(hit.obj.localId, hit.fullId ?: hit.obj.fullId), knownNames)
            } ?: "Select an object from Nearby to inspect"
        } else {
            "${displayedResults.size} matches in region" +
                (if (isOrderFrozen) " · Order frozen" else "") +
                (activeBeacon?.let { " · Beacon: ${it.label}" } ?: "")
        },
        accentColor = cs.primary,
        onClose = onClose,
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
                        text = "No object selected yet. Choose an object from Nearby or inspect the closest object.",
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
                            Text("Browse Nearby")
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
                                Text("Inspect Nearest")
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
                            Text(props?.touchName?.takeIf { it.isNotBlank() } ?: "Touch")
                        }
                        ThemedButton(
                            onClick = {
                                onFocusTarget(
                                    CameraFocusTarget(
                                        fallbackPosition = inspectHit.worldPoint,
                                        localId = obj.localId,
                                        fullId = inspectHit.fullId ?: obj.fullId,
                                        displayName = resolveObjectDisplayName(obj, props, knownNames),
                                    ),
                                )
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) {
                            Text("Focus")
                        }
                        ThemedButton(
                            onClick = { host.subViews.select(ScreenSubViewRegistry.SCREEN_OBJECTS, "nearby") },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            variant = ThemedButtonVariant.TEXT,
                        ) {
                            Text("Back to Nearby")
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
            ThemedTextField(
                value = queryText,
                onValueChange = { queryText = it },
                label = { Text(stringResource(R.string.world_area_search_search_nearby_objects_avatars)) },
                placeholder = { Text(stringResource(R.string.world_area_search_search_name_hover_text_owner)) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (queryText.isNotEmpty()) {
                        ThemedIconButton(onClick = { queryText = "" }) {
                            Icon(Icons.Filled.Clear, contentDescription = "Clear search")
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("area_search_input"),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ThemedChip(
                    selected = includeObjects,
                    onClick = { includeObjects = !includeObjects },
                    label = { Text(stringResource(R.string.world_area_search_objects)) },
                    modifier = Modifier.testTag("area_filter_objects"),
                )
                ThemedChip(
                    selected = includeAvatars,
                    onClick = { includeAvatars = !includeAvatars },
                    label = { Text(stringResource(R.string.world_area_search_avatars)) },
                    modifier = Modifier.testTag("area_filter_avatars"),
                )
                ThemedChip(
                    selected = onlyScripted,
                    onClick = { onlyScripted = !onlyScripted },
                    label = { Text(stringResource(R.string.world_area_search_scripted)) },
                    modifier = Modifier.testTag("area_filter_scripted"),
                )
                ThemedChip(
                    selected = onlyHoverText,
                    onClick = { onlyHoverText = !onlyHoverText },
                    label = { Text(stringResource(R.string.world_area_search_hover_text)) },
                    modifier = Modifier.testTag("area_filter_hover"),
                )
                ThemedChip(
                    selected = onlyLights,
                    onClick = { onlyLights = !onlyLights },
                    label = { Text(stringResource(R.string.world_area_search_lights)) },
                    modifier = Modifier.testTag("area_filter_lights"),
                )
                ThemedChip(
                    selected = freezeOrder,
                    onClick = { freezeOrder = !freezeOrder },
                    label = { Text(stringResource(R.string.world_area_search_freeze_order)) },
                    modifier = Modifier.testTag("area_filter_freeze_order"),
                )
            }

            if (activeBeacon != null) {
                ThemedHudChip(
                    label = "Clear Active Beacon (${activeBeacon!!.label})",
                    icon = Icons.Filled.Clear,
                    active = true,
                    accent = cs.tertiary,
                    onClick = { host.setActiveBeacon(null) },
                    modifier = Modifier.fillMaxWidth().testTag("area_search_clear_beacon"),
                )
            }

            // Resolving object names status while region name replies arrive
            if (resolvingCount > 0) {
                Text(
                    text = pluralStringResource(R.plurals.shell_area_search_resolving_names, resolvingCount, resolvingCount),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.linkpointPoliteStatus(),
                )
            }

            sitStandStatus?.let { status ->
                Text(
                    text = status,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.primary,
                    modifier = Modifier.linkpointPoliteStatus(),
                )
            }

            if (displayedResults.isEmpty()) {
                Text(
                    text = stringResource(R.string.world_area_search_no_matching_objects_or_residents),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier
                        .padding(vertical = 8.dp)
                        .linkpointPoliteStatus(),
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .onFocusChanged { focusState -> listHasFocus = focusState.hasFocus },
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(displayedResults.take(150), key = { it.localId }) { item ->
                        val canPay = item.fullId != null && (!item.isAvatar || item.fullId != session.selfId)
                        val sceneOwnerId = session.scene.get(item.localId)?.ownerId?.takeUnless { it == Messages.NULL_UUID }
                        val profileTarget = when {
                            item.isAvatar && item.fullId != null && item.fullId != Messages.NULL_UUID ->
                                item.fullId!! to item.name

                            !item.isAvatar && sceneOwnerId != null ->
                                sceneOwnerId to (item.ownerName ?: session.knownName(sceneOwnerId) ?: "Resident")

                            else -> null
                        }
                        AreaSearchResultRow(
                            item = item,
                            isBeaconActive = activeBeacon?.localId == item.localId,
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
                            onTouch = {
                                if (runConnectedSessionAction(session, disconnectedMsg, { sitStandStatus = it }) {
                                        val _ = session.touchObject(item.localId, 0, item.worldPos, Vec3.ZERO, Vec3.ZERO)
                                    }
                                ) {
                                    sitStandStatus = null
                                }
                            },
                            isSeatedOnItem = isSeated && seatedObjectLocalId != null && seatedObjectLocalId == item.localId,
                            onSit = {
                                item.fullId?.let { id ->
                                    val ok = session.sitOn(id)
                                    sitStandStatus = if (ok) null else "Sit blocked by RLVa"
                                }
                            },
                            onStand = {
                                val ok = session.standUp()
                                sitStandStatus = if (ok) null else "Stand blocked by RLVa"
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
        }
    }
    if (!showInlineInspect) {
        detailsHit?.let { hit ->
            ObjectDetailsDialog(host = host, hit = hit, onDismiss = { detailsHit = null })
        }
    }
}

@Composable
private fun AreaSearchResultRow(
    item: AreaSearchItem,
    isBeaconActive: Boolean,
    onToggleBeacon: () -> Unit,
    onFocus: () -> Unit,
    onTouch: () -> Unit,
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
    val touchLabel = stringResource(R.string.world_area_search_action_touch)
    val sitLabel = stringResource(R.string.world_area_search_action_sit)
    val standLabel = stringResource(R.string.world_area_search_action_stand)
    val moreLabel = stringResource(R.string.world_area_search_action_more)
    val inspectLabel = stringResource(R.string.world_area_search_action_inspect)
    val profileLabel = stringResource(
        if (item.isAvatar) R.string.world_area_search_action_resident_profile else R.string.world_area_search_action_owner_profile,
    )
    val payLabel = stringResource(R.string.world_area_search_action_pay)

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("area_search_row_${item.localId}"),
        shape = MaterialTheme.shapes.small,
        color = if (isBeaconActive) cs.primaryContainer.copy(alpha = 0.45f) else cs.surfaceContainerLow,
        border = BorderStroke(1.dp, if (isBeaconActive) cs.primary else cs.outlineVariant.copy(alpha = 0.5f)),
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val tags = buildList {
                        add("%.1f m".format(item.distanceMeters))
                        if (item.isAvatar) add("Avatar")
                        if (item.isScripted) add("Scripted")
                        if (item.isLight) add("Light")
                        item.ownerName?.let { add(it) }
                    }.joinToString(" · ")
                    Text(
                        text = tags,
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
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
                        DropdownMenu(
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
