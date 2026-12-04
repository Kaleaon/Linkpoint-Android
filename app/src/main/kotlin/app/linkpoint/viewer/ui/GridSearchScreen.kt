package app.linkpoint.viewer.ui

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
import app.linkpoint.core.model.GridSearchTab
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
@Composable
fun GridSearchScreen(host: ViewerHost) {
    val searchState by host.session.gridSearch.collectAsState()
    var query by rememberSaveable { mutableStateOf(searchState.query) }
    var tab by rememberSaveable { mutableStateOf(searchState.tab) }
    var profileTarget by remember { mutableStateOf<Pair<UUID, String>?>(null) }
    var selectedClassified by remember { mutableStateOf<AvatarClassifiedDetail?>(null) }
    var loadingClassified by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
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

            if (searchState.searching || loadingClassified) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .linkpointPoliteStatus(
                            if (loadingClassified) "Loading classified details…"
                            else "Searching ${tab.label.lowercase()}…",
                        ),
                )
            }
            statusMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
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
                            SearchResultCard(
                                title = p.name,
                                subtitle = buildString {
                                    append("Traffic: %.0f".format(p.dwell))
                                    if (p.forSale) append(" · For Sale")
                                    if (p.auction) append(" · Auction")
                                },
                                actionLabel = "Teleport",
                                onAction = {
                                    scope.launch {
                                        runCatching { host.session.teleport(p.name) }
                                            .onFailure { statusMessage = it.message ?: "Could not teleport to ${p.name}" }
                                    }
                                },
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
                            SearchResultCard(
                                title = ev.name,
                                subtitle = ev.date.ifBlank { "Scheduled event #${ev.eventId}" },
                                actionLabel = "Host",
                                onAction = { profileTarget = ev.ownerId to ev.name },
                            )
                        }
                    }
                    GridSearchTab.GROUPS -> {
                        if (searchState.groups.isEmpty() && !searchState.searching) {
                            item { EmptySearchHint("Search communities and groups across the grid.") }
                        }
                        items(searchState.groups, key = { it.groupId }) { g ->
                            SearchResultCard(
                                title = g.groupName,
                                subtitle = "${g.members} members",
                                actionLabel = null,
                                onAction = {},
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
                                        loadingClassified = true
                                        statusMessage = null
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
                                        loadingClassified = false
                                    }
                                },
                            )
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
        modifier = Modifier.fillMaxWidth(),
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
                OutlinedButton(onClick = onAction, modifier = Modifier.defaultMinSize(minHeight = 40.dp)) {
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
