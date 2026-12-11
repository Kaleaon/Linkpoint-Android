package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sell
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.linkpoint.core.model.AvatarClassifiedDetail
import app.linkpoint.core.model.EventDirectoryInfo
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.ParcelDirectoryInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import java.util.UUID
import kotlinx.coroutines.launch

/**
 * Theme-matched Second Life / OpenSim Grid Directory Search (Places, Events, Groups, People, Classifieds).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GridSearchScreen(host: ViewerHost) {
    val searchState by host.session.gridSearch.collectAsState()
    val myGroups by host.session.groups.collectAsState()
    var query by rememberSaveable { mutableStateOf(searchState.query) }
    var tab by rememberSaveable { mutableStateOf(searchState.tab) }
    var profileTarget by remember { mutableStateOf<Pair<UUID, String>?>(null) }
    var selectedPlace by remember { mutableStateOf<ParcelDirectoryInfo?>(null) }
    var selectedEvent by remember { mutableStateOf<Pair<EventDirectoryInfo, UUID>?>(null) }
    var selectedGroup by remember { mutableStateOf<GroupProfile?>(null) }
    var confirmJoinFeeGroupId by remember { mutableStateOf<UUID?>(null) }
    var joiningGroup by remember { mutableStateOf(false) }
    var selectedClassified by remember { mutableStateOf<AvatarClassifiedDetail?>(null) }
    var loadingLabel by remember { mutableStateOf<String?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()

    Box(Modifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.TopCenter) {
        ThemedToolPanel(
            title = "Grid Search",
            subtitle = "Search Places, Events, Groups, People & Classifieds across the grid",
            modifier = Modifier.fillMaxSize().widthIn(max = 760.dp).testTag("grid_search_screen"),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (t in GridSearchTab.entries) {
                    val icon = when (t) {
                        GridSearchTab.PLACES -> Icons.Filled.LocationOn
                        GridSearchTab.EVENTS -> Icons.Filled.Event
                        GridSearchTab.GROUPS -> Icons.Filled.Groups
                        GridSearchTab.PEOPLE -> Icons.Filled.Person
                        GridSearchTab.CLASSIFIEDS -> Icons.Filled.Sell
                    }
                    ThemedHudChip(
                        label = t.label,
                        icon = icon,
                        active = tab == t,
                        onClick = {
                            tab = t
                            if (query.isNotBlank()) host.session.searchDirectory(t, query)
                        },
                        modifier = Modifier.testTag("grid_search_tab_${t.name.lowercase()}"),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it; statusMessage = null },
                    label = { Text("Search ${tab.label.lowercase()}") },
                    singleLine = true,
                    modifier = Modifier.weight(1f).testTag("grid_search_input"),
                )
                Button(
                    onClick = {
                        statusMessage = null
                        statusIsError = true
                        runCatching { host.session.searchDirectory(tab, query) }
                            .onFailure { statusMessage = it.message ?: "Search failed" }
                    },
                    enabled = !searchState.searching,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("grid_search_submit"),
                ) {
                    Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Find")
                }
            }

            if (searchState.searching || loadingLabel != null || joiningGroup) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .linkpointPoliteStatus(
                            loadingLabel
                                ?: if (joiningGroup) "Joining group…"
                                else "Searching ${tab.label.lowercase()}…",
                        ),
                )
            }
            statusMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (statusIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.linkpointPoliteStatus(),
                )
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                when (tab) {
                    GridSearchTab.PLACES -> {
                        if (searchState.places.isEmpty() && !searchState.searching) {
                            item { EmptySearchHint("Enter a keyword and tap Find to search grid places.") }
                        }
                        items(searchState.places, key = { it.parcelId }) { p ->
                            val openPlaceInspector: () -> Unit = {
                                scope.launch {
                                    loadingLabel = "Loading parcel details…"
                                    statusMessage = null
                                    statusIsError = true
                                    runCatching { host.session.requestParcelInfo(p.parcelId) }
                                        .onSuccess { info ->
                                            if (info != null) {
                                                selectedPlace = info
                                            } else {
                                                statusMessage = "Parcel details unavailable for ${p.name}"
                                            }
                                        }
                                        .onFailure {
                                            statusMessage = it.message ?: "Failed to load details for ${p.name}"
                                        }
                                    loadingLabel = null
                                }
                            }
                            SearchResultCard(
                                title = p.name,
                                subtitle = buildString {
                                    append("Traffic: %.0f".format(p.dwell))
                                    if (p.forSale) append(" · For Sale")
                                    if (p.auction) append(" · Auction")
                                },
                                actionLabel = "Inspect",
                                onAction = openPlaceInspector,
                            )
                        }
                    }
                    GridSearchTab.PEOPLE -> {
                        if (searchState.people.isEmpty() && !searchState.searching) {
                            item { EmptySearchHint("Search residents by name to inspect profiles or send IMs.") }
                        }
                        items(searchState.people, key = { it.agentId }) { person ->
                            SearchResultCard(
                                title = person.fullName,
                                subtitle = if (person.online) "Online" else "Offline / Hidden",
                                actionLabel = "Profile",
                                onAction = { profileTarget = person.agentId to person.fullName },
                            )
                        }
                    }
                    GridSearchTab.EVENTS -> {
                        if (searchState.events.isEmpty() && !searchState.searching) {
                            item { EmptySearchHint("Search live & upcoming grid events.") }
                        }
                        items(searchState.events, key = { it.eventId }) { ev ->
                            val openEventInspector: () -> Unit = {
                                scope.launch {
                                    loadingLabel = "Loading event details…"
                                    statusMessage = null
                                    statusIsError = true
                                    runCatching { host.session.requestEventInfo(ev.eventId) }
                                        .onSuccess { info ->
                                            if (info != null) {
                                                selectedEvent = info to ev.ownerId
                                            } else {
                                                statusMessage = "Event details unavailable for ${ev.name}"
                                            }
                                        }
                                        .onFailure {
                                            statusMessage = it.message ?: "Failed to load details for ${ev.name}"
                                        }
                                    loadingLabel = null
                                }
                            }
                            SearchResultCard(
                                title = ev.name,
                                subtitle = ev.date.ifBlank { "Scheduled event #${ev.eventId}" },
                                actionLabel = "Details",
                                onAction = openEventInspector,
                            )
                        }
                    }
                    GridSearchTab.GROUPS -> {
                        if (searchState.groups.isEmpty() && !searchState.searching) {
                            item { EmptySearchHint("Search communities and groups across the grid.") }
                        }
                        items(searchState.groups, key = { it.groupId }) { g ->
                            val isMember = myGroups.any { it.id == g.groupId }
                            val openGroupInspector: () -> Unit = {
                                scope.launch {
                                    loadingLabel = "Loading group profile…"
                                    statusMessage = null
                                    statusIsError = true
                                    confirmJoinFeeGroupId = null
                                    runCatching { host.session.requestGroupProfileAsync(g.groupId) }
                                        .onSuccess { profile ->
                                            if (profile != null) {
                                                selectedGroup = profile
                                            } else {
                                                statusMessage = "Group profile unavailable for ${g.groupName}"
                                            }
                                        }
                                        .onFailure {
                                            statusMessage = it.message ?: "Failed to load profile for ${g.groupName}"
                                        }
                                    loadingLabel = null
                                }
                            }
                            SearchResultCard(
                                title = g.groupName,
                                subtitle = buildString {
                                    append("${g.members} members")
                                    if (isMember) append(" · Member")
                                },
                                actionLabel = "Details",
                                onAction = openGroupInspector,
                            )
                        }
                    }
                    GridSearchTab.CLASSIFIEDS -> {
                        if (searchState.classifieds.isEmpty() && !searchState.searching) {
                            item { EmptySearchHint("Search grid classifieds.") }
                        }
                        items(searchState.classifieds, key = { it.classifiedId }) { c ->
                            SearchResultCard(
                                title = c.name,
                                subtitle = "Listing fee: L$${c.priceForListing}",
                                actionLabel = "Details",
                                onAction = {
                                    scope.launch {
                                        loadingLabel = "Loading classified details…"
                                        statusMessage = null
                                        statusIsError = true
                                        runCatching { host.session.requestClassifiedDetail(c.classifiedId) }
                                            .onSuccess { detail ->
                                                if (detail != null) {
                                                    selectedClassified = detail
                                                } else {
                                                    statusMessage = "Classified details unavailable"
                                                }
                                            }
                                            .onFailure {
                                                statusMessage = it.message ?: "Failed to load classified details"
                                            }
                                        loadingLabel = null
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    // Place Inspector Sheet (resolved via ParcelInfoRequest -> ParcelInfoReply)
    selectedPlace?.let { info ->
        Dialog(
            onDismissRequest = { selectedPlace = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            ThemedToolPanel(
                title = info.name.ifBlank { "Parcel" },
                subtitle = buildString {
                    append(info.simName.ifBlank { "Region ${info.gridX}, ${info.gridY}" })
                    append(" (${info.localX.toInt()}, ${info.localY.toInt()}, ${info.localZ.toInt()})")
                    append(" · ${info.maturityLabel}")
                    append(" · Traffic: %.0f".format(info.dwell))
                },
                onClose = { selectedPlace = null },
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp)
                    .padding(16.dp)
                    .testTag("grid_search_place_dialog"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = info.description.ifBlank { "No description." },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    val meta = buildList {
                        if (info.actualArea > 0) add("Area: ${info.actualArea} m²")
                        if (info.salePrice > 0) add("For Sale: L$${info.salePrice}")
                        if (info.auctionId > 0) add("Auction #${info.auctionId}")
                    }
                    if (meta.isNotEmpty()) {
                        Text(
                            text = meta.joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    if (info.ownerId != Messages.NULL_UUID) {
                        OutlinedButton(
                            onClick = {
                                val ownerId = info.ownerId
                                val ownerName = host.session.knownName(ownerId) ?: "Resident"
                                selectedPlace = null
                                profileTarget = ownerId to ownerName
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("grid_search_place_owner_profile"),
                        ) {
                            Text("Owner Profile")
                        }
                    }
                    Button(
                        onClick = {
                            val label = "${info.name.ifBlank { info.simName }} (${info.localX.toInt()}, ${info.localY.toInt()}, ${info.localZ.toInt()})"
                            val handle = info.regionHandle
                            selectedPlace = null
                            if (handle != 0L) {
                                host.teleportByRegionHandle(
                                    regionHandle = handle,
                                    x = info.localX,
                                    y = info.localY,
                                    z = info.localZ,
                                    destinationLabel = label,
                                )
                            } else if (info.simName.isNotBlank()) {
                                host.teleportToLocation(info.simName, info.localX, info.localY, info.localZ)
                            } else {
                                statusIsError = true
                                statusMessage = "Destination coordinates unavailable for ${info.name}"
                            }
                        },
                        enabled = info.regionHandle != 0L || info.simName.isNotBlank(),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_place_teleport"),
                    ) {
                        Text("Teleport")
                    }
                }
            }
        }
    }

    // Event Inspector Sheet (resolved via EventInfoRequest -> EventInfoReply)
    selectedEvent?.let { (info, ownerId) ->
        Dialog(
            onDismissRequest = { selectedEvent = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            ThemedToolPanel(
                title = info.name.ifBlank { "Event #${info.eventId}" },
                subtitle = buildList {
                    info.category.takeIf { it.isNotBlank() }?.let { add(it) }
                    info.date.takeIf { it.isNotBlank() }?.let { add(it) }
                    if (info.durationMinutes > 0L) add("${info.durationMinutes} min")
                    add(info.maturityLabel)
                }.joinToString(" · "),
                onClose = { selectedEvent = null },
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp)
                    .padding(16.dp)
                    .testTag("grid_search_event_dialog"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = info.description.ifBlank { "No description." },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    val locationLabel = buildString {
                        append(info.simName.ifBlank { "Region ${info.gridX}, ${info.gridY}" })
                        append(" (${info.localX.toInt()}, ${info.localY.toInt()}, ${info.localZ.toInt()})")
                        if (info.cover > 0L) append(" · Cover: L$${info.amount}")
                        if (info.creator.isNotBlank()) append(" · Host: ${info.creator}")
                    }
                    Text(
                        text = locationLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    if (ownerId != Messages.NULL_UUID) {
                        OutlinedButton(
                            onClick = {
                                val hostName = info.creator.ifBlank { host.session.knownName(ownerId) ?: "Host" }
                                selectedEvent = null
                                profileTarget = ownerId to hostName
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("grid_search_event_host_profile"),
                        ) {
                            Text("Host Profile")
                        }
                    }
                    Button(
                        onClick = {
                            val label = "${info.name.ifBlank { info.simName }} (${info.localX.toInt()}, ${info.localY.toInt()}, ${info.localZ.toInt()})"
                            val handle = info.regionHandle
                            selectedEvent = null
                            if (handle != 0L) {
                                host.teleportByRegionHandle(
                                    regionHandle = handle,
                                    x = info.localX,
                                    y = info.localY,
                                    z = info.localZ,
                                    destinationLabel = label,
                                )
                            } else if (info.simName.isNotBlank()) {
                                host.teleportToLocation(info.simName, info.localX, info.localY, info.localZ)
                            } else {
                                statusIsError = true
                                statusMessage = "Destination coordinates unavailable for ${info.name}"
                            }
                        },
                        enabled = info.regionHandle != 0L || info.simName.isNotBlank(),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_event_teleport"),
                    ) {
                        Text("Teleport")
                    }
                }
            }
        }
    }

    // Group Inspector Sheet (resolved via GroupProfileRequest -> GroupProfileReply)
    selectedGroup?.let { profile ->
        val isMember = myGroups.any { it.id == profile.groupId }
        val needsFeeConfirmation = !isMember && profile.openEnrollment && profile.membershipFee > 0 && confirmJoinFeeGroupId == profile.groupId
        Dialog(
            onDismissRequest = {
                selectedGroup = null
                confirmJoinFeeGroupId = null
            },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            ThemedToolPanel(
                title = profile.name.ifBlank { "Group" },
                subtitle = buildString {
                    append("${profile.memberCount} members · ")
                    append(if (profile.openEnrollment) "Open enrollment" else "Invite only")
                    append(if (profile.membershipFee > 0) " · Fee: L$${profile.membershipFee}" else " · Free")
                },
                onClose = {
                    selectedGroup = null
                    confirmJoinFeeGroupId = null
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp)
                    .padding(16.dp)
                    .testTag("grid_search_group_dialog"),
            ) {
                val cs = MaterialTheme.colorScheme
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = cs.surfaceContainer,
                        border = BorderStroke(1.dp, cs.outlineVariant),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            ProfileTexturePreview(
                                host = host,
                                textureId = profile.insigniaId,
                                contentDescription = "${profile.name.ifBlank { "Group" }} insignia",
                                modifier = Modifier.size(56.dp),
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = "Member title: ${profile.memberTitle.ifBlank { "—" }}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${profile.roleCount} roles · ${if (profile.openEnrollment) "Open enrollment" else "Invite only"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "CHARTER",
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurfaceVariant,
                        )
                        Text(
                            text = profile.charter.ifBlank { "No group charter provided." },
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurface,
                        )
                    }

                    if (!isMember && profile.openEnrollment && profile.membershipFee > 0) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = cs.surfaceContainer,
                            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.7f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Info,
                                    contentDescription = null,
                                    tint = if (needsFeeConfirmation) cs.tertiary else cs.primary,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = if (needsFeeConfirmation) {
                                        "Confirm joining ${profile.name} for L$${profile.membershipFee}. Tap Confirm Join to proceed."
                                    } else {
                                        "Joining this group charges a L$${profile.membershipFee} enrollment fee."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (needsFeeConfirmation) cs.tertiary else cs.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!needsFeeConfirmation && profile.founderId != Messages.NULL_UUID) {
                        OutlinedButton(
                            onClick = {
                                val founderId = profile.founderId
                                val founderName = host.session.knownName(founderId) ?: "Founder"
                                selectedGroup = null
                                confirmJoinFeeGroupId = null
                                profileTarget = founderId to founderName
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("grid_search_group_founder_profile"),
                        ) {
                            Text("Founder Profile")
                        }
                    }
                    if (isMember) {
                        OutlinedButton(
                            onClick = {
                                host.session.activateGroup(profile.groupId)
                                statusIsError = false
                                statusMessage = "Activated tag for ${profile.name}"
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("grid_search_group_activate"),
                        ) {
                            Text("Activate Tag")
                        }
                        Button(
                            onClick = {
                                host.session.startGroupSession(profile.groupId)
                                statusIsError = false
                                statusMessage = "Group chat started for ${profile.name}"
                                selectedGroup = null
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("grid_search_group_chat"),
                        ) {
                            Text("Group Chat")
                        }
                    } else if (profile.openEnrollment) {
                        if (needsFeeConfirmation) {
                            OutlinedButton(
                                onClick = { confirmJoinFeeGroupId = null },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            ) {
                                Text("Cancel")
                            }
                            Button(
                                enabled = !joiningGroup,
                                onClick = {
                                    scope.launch {
                                        joiningGroup = true
                                        confirmJoinFeeGroupId = null
                                        val ok = runCatching { host.session.joinGroup(profile.groupId) }.getOrDefault(false)
                                        joiningGroup = false
                                        statusIsError = !ok
                                        statusMessage = if (ok) "Joined ${profile.name}" else "Could not join ${profile.name}"
                                        if (ok) selectedGroup = null
                                    }
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("grid_search_group_join_confirm"),
                            ) {
                                Text("Confirm Join (L$${profile.membershipFee})")
                            }
                        } else {
                            Button(
                                enabled = !joiningGroup,
                                onClick = {
                                    if (profile.membershipFee > 0) {
                                        confirmJoinFeeGroupId = profile.groupId
                                    } else {
                                        scope.launch {
                                            joiningGroup = true
                                            val ok = runCatching { host.session.joinGroup(profile.groupId) }.getOrDefault(false)
                                            joiningGroup = false
                                            statusIsError = !ok
                                            statusMessage = if (ok) "Joined ${profile.name}" else "Could not join ${profile.name}"
                                            if (ok) selectedGroup = null
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("grid_search_group_join"),
                            ) {
                                Text(if (profile.membershipFee > 0) "Join Group (L$${profile.membershipFee})" else "Join Group")
                            }
                        }
                    } else {
                        OutlinedButton(
                            onClick = {},
                            enabled = false,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("grid_search_group_invite_only"),
                        ) {
                            Text("Invite Only")
                        }
                    }
                }
            }
        }
    }

    selectedClassified?.let { detail ->
        val lx = ((detail.posGlobalX % 256.0) + 256.0) % 256.0
        val ly = ((detail.posGlobalY % 256.0) + 256.0) % 256.0
        Dialog(
            onDismissRequest = { selectedClassified = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            ThemedToolPanel(
                title = detail.name.ifBlank { "Classified" },
                subtitle = listOf(
                    detail.parcelName.takeIf { it.isNotBlank() },
                    detail.simName.takeIf { it.isNotBlank() },
                    "L$${detail.priceForListing}",
                ).filterNotNull().joinToString(" · "),
                onClose = { selectedClassified = null },
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp)
                    .padding(16.dp)
                    .testTag("grid_search_classified_dialog"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = detail.description.ifBlank { "No description." },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    if (detail.creatorId != Messages.NULL_UUID) {
                        OutlinedButton(
                            onClick = {
                                val creatorId = detail.creatorId
                                val creatorName = host.session.knownName(creatorId) ?: "Resident"
                                selectedClassified = null
                                profileTarget = creatorId to creatorName
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("grid_search_classified_creator_profile"),
                        ) {
                            Text("Creator Profile")
                        }
                    }
                    if (detail.simName.isNotBlank()) {
                        Button(
                            onClick = {
                                val sim = detail.simName
                                val tz = detail.posGlobalZ.toFloat()
                                selectedClassified = null
                                host.teleportToLocation(sim, lx.toFloat(), ly.toFloat(), tz)
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("grid_search_classified_teleport"),
                        ) {
                            Text("Teleport")
                        }
                    }
                }
            }
        }
    }

    profileTarget?.let { (id, name) ->
        ProfileDialog(host = host, id = id, name = name, onDismiss = { profileTarget = null })
    }
}

@Composable
private fun SearchResultCard(
    title: String,
    subtitle: String,
    actionLabel: String?,
    onAction: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f),
        modifier = Modifier
            .fillMaxWidth()
            .then(if (actionLabel != null) Modifier.clickable(onClick = onAction) else Modifier),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (actionLabel != null) {
                OutlinedButton(onClick = onAction, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                    Text(actionLabel)
                }
            }
        }
    }
}

@Composable
private fun EmptySearchHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .padding(vertical = 12.dp)
            .linkpointPoliteStatus(),
    )
}
