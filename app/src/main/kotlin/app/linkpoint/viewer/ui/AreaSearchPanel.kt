package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AreaSearchEngine
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.AreaSearchQuery
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Firestorm-style **Area Search** panel with live in-world 3D beacon toggling, focus camera,
 * and quick touch actions. Styled via [ThemedToolPanel] to match all 6 Layout Packs.
 */
@Composable
fun AreaSearchPanel(
    host: ViewerHost,
    onFocusTarget: (Vec3) -> Unit = { host.focusCameraTarget.value = it },
    onClose: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val session = host.session
    val region by session.region.collectAsState()
    val knownNames by session.knownNames.collectAsState()
    val isSeated by session.isSeated.collectAsState()
    val activeBeacon by host.activeBeacon.collectAsState()
    val cs = MaterialTheme.colorScheme

    var queryText by remember { mutableStateOf("") }
    var includeObjects by remember { mutableStateOf(true) }
    var includeAvatars by remember { mutableStateOf(true) }
    var onlyScripted by remember { mutableStateOf(false) }
    var onlyHoverText by remember { mutableStateOf(false) }
    var onlyLights by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var detailsHit by remember { mutableStateOf<PickHit?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    var resolvingNamesCount by remember { mutableIntStateOf(0) }

    // Prefetch missing root object names in paced UDP batches when Area Search opens.
    LaunchedEffect(session, region?.handle) {
        try {
            session.prefetchMissingObjectNames { remaining ->
                resolvingNamesCount = remaining
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            resolvingNamesCount = 0
        }
    }

    // Refresh results once per second while open so moving objects/avatars update distances.
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            tick++
        }
    }

    val refPos =
        remember(tick) {
            session.agentPosition.value ?: Vec3(128f, 128f, 30f)
        }

    val results =
        remember(
            queryText,
            includeObjects,
            includeAvatars,
            onlyScripted,
            onlyHoverText,
            onlyLights,
            knownNames,
            tick,
        ) {
            AreaSearchEngine.search(
                scene = session.scene,
                referencePos = refPos,
                query =
                AreaSearchQuery(
                    text = queryText,
                    includeObjects = includeObjects,
                    includeAvatars = includeAvatars,
                    onlyScripted = onlyScripted,
                    onlyWithHoverText = onlyHoverText,
                    onlyLights = onlyLights,
                ),
                nameLookup = { knownNames[it] ?: session.knownName(it) },
            )
        }

    val panelSubtitle =
        buildString {
            append("${results.size} matches in region")
            if (resolvingNamesCount > 0) {
                append(" · Resolving $resolvingNamesCount names…")
            }
            activeBeacon?.let { append(" · Beacon: ${it.label}") }
        }

    ThemedToolPanel(
        title = "Area Search",
        subtitle = panelSubtitle,
        accentColor = cs.primary,
        onClose = onClose,
        modifier = modifier.testTag("area_search_panel"),
    ) {
        OutlinedTextField(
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
            modifier =
            Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("area_search_input"),
        )

        Row(
            modifier =
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FilterChip(
                selected = includeObjects,
                onClick = { includeObjects = !includeObjects },
                label = { Text(stringResource(R.string.world_area_search_objects)) },
                modifier = Modifier.testTag("area_filter_objects"),
            )
            FilterChip(
                selected = includeAvatars,
                onClick = { includeAvatars = !includeAvatars },
                label = { Text(stringResource(R.string.world_area_search_avatars)) },
                modifier = Modifier.testTag("area_filter_avatars"),
            )
            FilterChip(
                selected = onlyScripted,
                onClick = { onlyScripted = !onlyScripted },
                label = { Text(stringResource(R.string.world_area_search_scripted)) },
                modifier = Modifier.testTag("area_filter_scripted"),
            )
            FilterChip(
                selected = onlyHoverText,
                onClick = { onlyHoverText = !onlyHoverText },
                label = { Text(stringResource(R.string.world_area_search_hover_text)) },
                modifier = Modifier.testTag("area_filter_hover"),
            )
            FilterChip(
                selected = onlyLights,
                onClick = { onlyLights = !onlyLights },
                label = { Text(stringResource(R.string.world_area_search_lights)) },
                modifier = Modifier.testTag("area_filter_lights"),
            )
        }

        if (isSeated) {
            ThemedHudChip(
                label = "Stand Up",
                icon = Icons.AutoMirrored.Filled.DirectionsWalk,
                active = true,
                accent = cs.secondary,
                onClick = {
                    session.standUp()
                    statusText = "Standing up"
                },
                modifier =
                Modifier
                    .fillMaxWidth()
                    .testTag("area_search_stand_button"),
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

        statusText?.let { msg ->
            Text(
                text = msg,
                style = MaterialTheme.typography.labelMedium,
                color = cs.primary,
                modifier =
                Modifier
                    .padding(vertical = 2.dp)
                    .linkpointPoliteStatus()
                    .testTag("area_search_status_banner"),
            )
        }

        if (results.isEmpty()) {
            Text(
                text = stringResource(R.string.world_area_search_no_matching_objects_or_residents),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier =
                Modifier
                    .padding(vertical = 8.dp)
                    .linkpointPoliteStatus(),
            )
        } else {
            LazyColumn(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(results.take(150), key = { it.localId }) { item ->
                    val canPay = item.fullId != null && (!item.isAvatar || item.fullId != session.selfId)
                    val sceneObj = session.scene.get(item.localId)
                    val sceneOwnerId = sceneObj?.ownerId?.takeUnless { it == Messages.NULL_UUID }
                    val profileTarget =
                        when {
                            item.isAvatar && item.fullId != null && item.fullId != Messages.NULL_UUID -> {
                                item.fullId!! to item.name
                            }

                            !item.isAvatar && sceneOwnerId != null -> {
                                sceneOwnerId to (item.ownerName ?: session.knownName(sceneOwnerId) ?: "Resident")
                            }

                            else -> {
                                null
                            }
                        }
                    val openDetails: (() -> Unit)? =
                        if (!item.isAvatar && sceneObj != null) {
                            {
                                detailsHit =
                                    WorldPicker.defaultTouchHit(
                                        obj = sceneObj,
                                        worldPos = item.worldPos,
                                        distance = item.distanceMeters,
                                        faceIndex = 0,
                                    )
                            }
                        } else {
                            null
                        }
                    val onSit: (() -> Unit)? =
                        if (!item.isAvatar && item.fullId != null) {
                            {
                                val id = item.fullId!!
                                val ok = session.sitOn(id)
                                statusText = if (ok) "Sitting on ${item.name}" else "Sit blocked by RLVa"
                            }
                        } else {
                            null
                        }
                    AreaSearchResultRow(
                        item = item,
                        isSeated = isSeated,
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
                            statusText = "Touched ${item.name}"
                        },
                        onSit = onSit,
                        onStand = {
                            session.standUp()
                            statusText = "Standing up"
                        },
                        onInspect = openDetails,
                        onOpenProfile =
                        profileTarget?.let { (pid, pname) ->
                            { host.openProfile(pid, pname) }
                        },
                        onPay =
                        if (canPay) {
                            {
                                val fid = item.fullId ?: return@AreaSearchResultRow
                                val target =
                                    if (item.isAvatar) {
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

    detailsHit?.let { hit ->
        ObjectDetailsDialog(
            host = host,
            hit = hit,
            onDismiss = { detailsHit = null },
        )
    }
}

@Composable
private fun AreaSearchResultRow(
    item: AreaSearchItem,
    isSeated: Boolean,
    isBeaconActive: Boolean,
    onToggleBeacon: () -> Unit,
    onFocus: () -> Unit,
    onTouch: () -> Unit,
    onSit: (() -> Unit)? = null,
    onStand: () -> Unit = {},
    onInspect: (() -> Unit)? = null,
    onOpenProfile: (() -> Unit)? = null,
    onPay: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val rowMod =
        if (onInspect != null) {
            Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onInspect)
                .testTag("area_search_row_${item.localId}")
        } else {
            Modifier
                .fillMaxWidth()
                .testTag("area_search_row_${item.localId}")
        }
    Surface(
        modifier = rowMod,
        shape = MaterialTheme.shapes.small,
        color = if (isBeaconActive) cs.primaryContainer.copy(alpha = 0.45f) else cs.surfaceContainerLow,
        border = BorderStroke(1.dp, if (isBeaconActive) cs.primary else cs.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Column(
            modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val tags =
                    buildList {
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

            Row(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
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
                if (!item.isAvatar) {
                    IconButton(
                        onClick = onTouch,
                        modifier =
                        Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("area_search_touch_${item.localId}"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.TouchApp,
                            contentDescription = "Touch object",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    if (isSeated) {
                        IconButton(
                            onClick = onStand,
                            modifier =
                            Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("area_search_stand_${item.localId}"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.DirectionsWalk,
                                contentDescription = "Stand up",
                                tint = cs.secondary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    } else if (onSit != null) {
                        IconButton(
                            onClick = onSit,
                            modifier =
                            Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("area_search_sit_${item.localId}"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.EventSeat,
                                contentDescription = "Sit on object",
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    if (onInspect != null) {
                        IconButton(
                            onClick = onInspect,
                            modifier =
                            Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("area_search_inspect_${item.localId}"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Info,
                                contentDescription = "Inspect object details",
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
                if (onOpenProfile != null) {
                    IconButton(
                        onClick = onOpenProfile,
                        modifier =
                        Modifier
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
            }
        }
    }
}
