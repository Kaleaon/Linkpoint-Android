package app.linkpoint.viewer.ui

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.R

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AreaSearchEngine
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.AreaSearchQuery
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberFrozenOrderList
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.delay
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedTextField

/**
 * Firestorm-style **Area Search** panel with live in-world 3D beacon toggling, focus camera,
 * and quick touch actions. Styled via [ThemedToolPanel] to match all 6 Layout Packs.
 */
@Composable
fun AreaSearchPanel(
    host: ViewerHost,
    modifier: Modifier = Modifier,
    onFocusTarget: (Vec3) -> Unit = { host.focusCameraTarget.value = it },
    onClose: (() -> Unit)? = null,
) {
    val session = host.session
    val activeBeacon by host.activeBeacon.collectAsState()
    val knownNames by session.knownNames.collectAsState()
    val isSeated by session.isSeated.collectAsState()
    var resolvingCount by remember { mutableIntStateOf(0) }
    var sitStandStatus by remember { mutableStateOf<String?>(null) }
    var detailsHit by remember { mutableStateOf<PickHit?>(null) }

    // Prefetch missing object names so rows resolve from placeholders to real names.
    LaunchedEffect(Unit) {
        val _ = runCatching {
            session.prefetchMissingObjectNames { remaining -> resolvingCount = remaining }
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
    var tick by remember { mutableIntStateOf(0) }

    // Refresh results once per second while open so moving objects/avatars update distances.
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            tick++
        }
    }

    val refPos = remember(tick) {
        session.agentPosition.value ?: Vec3(128f, 128f, 30f)
    }

    val results = remember(
        queryText,
        includeObjects,
        includeAvatars,
        onlyScripted,
        onlyHoverText,
        onlyLights,
        tick,
        knownNames,
    ) {
        AreaSearchEngine.search(
            scene = session.scene,
            referencePos = refPos,
            query = AreaSearchQuery(
                text = queryText,
                includeObjects = includeObjects,
                includeAvatars = includeAvatars,
                onlyScripted = onlyScripted,
                onlyWithHoverText = onlyHoverText,
                onlyLights = onlyLights,
            ),
            nameLookup = { session.knownName(it) },
        )
    }

    val isOrderFrozen = freezeOrder || listHasFocus || listState.isScrollInProgress
    val displayedResults = rememberFrozenOrderList(
        items = results,
        frozen = isOrderFrozen,
        keySelector = { it.localId },
    )

    ThemedToolPanel(
        title = "Area Search",
        subtitle = "${displayedResults.size} matches in region" +
            (if (isOrderFrozen) " · Order frozen" else "") +
            (activeBeacon?.let { " · Beacon: ${it.label}" } ?: ""),
        accentColor = cs.primary,
        onClose = onClose,
        modifier = modifier.testTag("area_search_panel"),
    ) {
        ThemedTextField(
            value = queryText,
            onValueChange = { queryText = it },
            label = { Text(stringResource(R.string.world_area_search_search_nearby_objects_avatars)) },
            placeholder = { Text(stringResource(R.string.world_area_search_search_name_hover_text_owner)) },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (queryText.isNotEmpty()) {
                    IconButton(onClick = { queryText = "" }) {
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
                        onFocus = { onFocusTarget(item.worldPos) },
                        onTouch = {
                            session.touchObject(item.localId, 0, item.worldPos, Vec3.ZERO, Vec3.ZERO)
                        },
                        isSeated = isSeated,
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
                        } else null,
                    )
                }
            }
        }
    }
    detailsHit?.let { hit ->
        ObjectDetailsDialog(host = host, hit = hit, onDismiss = { detailsHit = null })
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
    isSeated: Boolean = false,
    onSit: (() -> Unit)? = null,
    onStand: (() -> Unit)? = null,
    onInspect: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("area_search_row_${item.localId}"),
        shape = MaterialTheme.shapes.small,
        color = if (isBeaconActive) cs.primaryContainer.copy(alpha = 0.45f) else cs.surfaceContainerLow,
        border = BorderStroke(1.dp, if (isBeaconActive) cs.primary else cs.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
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

            IconButton(
                onClick = onToggleBeacon,
                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.Explore,
                    contentDescription = if (isBeaconActive) "Clear beacon" else "Set 3D beacon",
                    tint = if (isBeaconActive) cs.primary else cs.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(
                onClick = onFocus,
                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.CenterFocusStrong,
                    contentDescription = "Focus camera",
                    modifier = Modifier.size(20.dp),
                )
            }
            if (onOpenProfile != null) {
                IconButton(
                    onClick = onOpenProfile,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("area_search_profile_btn"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Person,
                        contentDescription = if (item.isAvatar) "Open resident profile" else "Open owner profile",
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (onPay != null) {
                IconButton(
                    onClick = onPay,
                    modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.AttachMoney,
                        contentDescription = "Pay L$",
                        tint = cs.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (!item.isAvatar && onInspect != null) {
                IconButton(
                    onClick = onInspect,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("area_search_inspect_${item.localId}"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = "Inspect object",
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (!item.isAvatar && isSeated && onStand != null) {
                IconButton(
                    onClick = onStand,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("area_search_stand_${item.localId}"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Person,
                        contentDescription = "Stand up",
                        modifier = Modifier.size(20.dp),
                    )
                }
            } else if (!item.isAvatar && onSit != null) {
                IconButton(
                    onClick = onSit,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("area_search_sit_${item.localId}"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Person,
                        contentDescription = "Sit here",
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (!item.isAvatar) {
                IconButton(
                    onClick = onTouch,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("area_search_touch_${item.localId}"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.TouchApp,
                        contentDescription = "Touch object",
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}
