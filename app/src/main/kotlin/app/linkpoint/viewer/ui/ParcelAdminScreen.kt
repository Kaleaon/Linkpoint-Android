package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.DirPeopleResult
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.ParcelAccessEntry
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.TerraformAction
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.UUID

internal const val LOADING_RESIDENT_LABEL = "Loading resident..."

internal data class ParcelResidentSuggestion(
    val agentId: UUID,
    val name: String,
    val source: String,
)

internal fun resolveResidentDisplayName(
    entryName: String,
    knownName: String?,
): String = entryName.trim().takeIf { it.isNotEmpty() }
    ?: knownName?.trim()?.takeIf { it.isNotEmpty() }
    ?: LOADING_RESIDENT_LABEL

internal fun parseFallbackUuid(input: String): UUID? {
    val trimmed = input.trim()
    if (trimmed.length != 36) return null
    return runCatching { UUID.fromString(trimmed) }
        .getOrNull()
        ?.takeUnless { it == Messages.NULL_UUID }
}

internal fun buildResidentSuggestions(
    query: String,
    directoryPeople: List<DirPeopleResult>,
    nearbyAvatars: List<NearbyAvatar>,
    friends: List<Friend>,
    knownNames: Map<UUID, String>,
    selfId: UUID? = null,
    limit: Int = 8,
): List<ParcelResidentSuggestion> {
    val needle = query.trim().lowercase()
    val seen = LinkedHashSet<UUID>()
    val out = ArrayList<ParcelResidentSuggestion>()

    fun addCandidate(
        id: UUID,
        rawName: String?,
        source: String,
    ) {
        if (id == Messages.NULL_UUID || id == selfId || !seen.add(id)) return
        val resolved =
            rawName?.trim()?.takeIf { it.isNotEmpty() }
                ?: knownNames[id]?.trim()?.takeIf { it.isNotEmpty() }
                ?: return
        if (needle.isNotEmpty() && needle !in resolved.lowercase()) return
        out += ParcelResidentSuggestion(agentId = id, name = resolved, source = source)
    }

    if (needle.isNotEmpty()) {
        for (person in directoryPeople) {
            val tag = if (person.online) "Directory · Online" else "Directory"
            addCandidate(person.agentId, person.fullName, tag)
        }
    }
    for (avatar in nearbyAvatars) {
        addCandidate(avatar.id, avatar.name, "Nearby")
    }
    for (friend in friends) {
        val tag = if (friend.online == true) "Friend · Online" else "Friend"
        addCandidate(friend.id, friend.name, tag)
    }
    return out.take(limit.coerceAtLeast(1))
}

private enum class ParcelAdminTab(
    val label: String,
) {
    GENERAL("General"),
    PERMISSIONS("Options"),
    ACCESS("Access & Return"),
    TERRAFORM("Terraform"),
    ESTATE("Land & Estate"),
}

/**
 * Full Land / Parcel Administration & Terraform tool, adapted to all 6 Linkpoint layout packs.
 */
@Composable
fun ParcelAdminScreen(host: ViewerHost) {
    val parcel by host.session.parcel.collectAsState()
    val region by host.session.region.collectAsState()
    val allowedList by host.session.parcelAllowedList.collectAsState()
    val bannedList by host.session.parcelBannedList.collectAsState()
    val knownNames by host.session.knownNames.collectAsState()
    val gridSearch by host.session.gridSearch.collectAsState()
    val nearbyAvatars by host.session.nearby.collectAsState()
    val friends by host.session.friends.collectAsState()
    var activeTab by rememberSaveable { mutableStateOf(ParcelAdminTab.GENERAL) }
    val p = parcel

    var name by remember(p?.localId, p?.name) { mutableStateOf(p?.name.orEmpty()) }
    var description by remember(p?.localId, p?.description) { mutableStateOf(p?.description.orEmpty()) }
    var musicUrl by remember(p?.localId, p?.musicUrl) { mutableStateOf(p?.musicUrl.orEmpty()) }
    var mediaUrl by remember(p?.localId, p?.mediaUrl) { mutableStateOf(p?.mediaUrl.orEmpty()) }
    var flags by remember(p?.localId, p?.parcelFlags) { mutableLongStateOf(p?.parcelFlags ?: 0L) }
    var residentQuery by remember { mutableStateOf("") }
    var statusText by remember { mutableStateOf<String?>(null) }

    var terraformAction by remember { mutableStateOf(TerraformAction.FLATTEN) }
    var brushSize by remember { mutableIntStateOf(1) }
    var brushRadius by remember { mutableFloatStateOf(4f) }

    DisposableEffect(host.worldInput) {
        onDispose {
            host.worldInput.textInputFocused = false
        }
    }

    LaunchedEffect(p?.ownerId) {
        val ownerId = p?.ownerId?.takeUnless { it == Messages.NULL_UUID } ?: return@LaunchedEffect
        if (knownNames[ownerId].isNullOrBlank()) {
            host.session.requestAvatarNames(listOf(ownerId))
        }
    }

    LaunchedEffect(activeTab, p?.localId) {
        if (activeTab == ParcelAdminTab.ACCESS && p != null && p.localId >= 0) {
            try {
                host.session.requestParcelAccessLists()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Disconnected or simulator not ready; ignore.
            }
        }
    }

    LaunchedEffect(activeTab, allowedList, bannedList, knownNames) {
        if (activeTab != ParcelAdminTab.ACCESS) return@LaunchedEffect
        val missingIds =
            (allowedList + bannedList)
                .map { it.agentId }
                .distinct()
                .filter { id ->
                    val entryName = (allowedList + bannedList).firstOrNull { it.agentId == id }?.name.orEmpty()
                    entryName.isBlank() && knownNames[id].isNullOrBlank()
                }
        if (missingIds.isNotEmpty()) {
            host.session.requestAvatarNames(missingIds)
        }
    }

    LaunchedEffect(activeTab, residentQuery) {
        if (activeTab != ParcelAdminTab.ACCESS) return@LaunchedEffect
        val trimmed = residentQuery.trim()
        if (trimmed.length < 2 || parseFallbackUuid(trimmed) != null) return@LaunchedEffect
        delay(350)
        try {
            host.session.searchPeople(trimmed)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Directory search requires an active simulator connection.
        }
    }

    Box(Modifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.TopCenter) {
        ThemedToolPanel(
            title = p?.name?.ifBlank { "Parcel Admin" } ?: "Land & Parcel",
            subtitle = "Region: ${region?.name ?: "—"} · ${p?.areaSqm ?: 0} m² · Prims ${p?.totalPrims ?: "—"}/${p?.maxPrims ?: "—"}",
            modifier = Modifier.fillMaxSize().widthIn(max = 760.dp).testTag("parcel_admin_screen"),
        ) {
            if (p == null) {
                Text(
                    stringResource(R.string.settings_parcel_admin_waiting_for_parcel_data_from),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.linkpointPoliteStatus(),
                )
                return@ThemedToolPanel
            }

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ThemedHudChip(
                    label = ParcelAdminTab.GENERAL.label,
                    icon = Icons.Filled.Tune,
                    active = activeTab == ParcelAdminTab.GENERAL,
                    onClick = { activeTab = ParcelAdminTab.GENERAL },
                    modifier = Modifier.testTag("parcel_tab_general"),
                )
                ThemedHudChip(
                    label = ParcelAdminTab.PERMISSIONS.label,
                    icon = Icons.Filled.Lock,
                    active = activeTab == ParcelAdminTab.PERMISSIONS,
                    onClick = { activeTab = ParcelAdminTab.PERMISSIONS },
                    modifier = Modifier.testTag("parcel_tab_options"),
                )
                ThemedHudChip(
                    label = ParcelAdminTab.ACCESS.label,
                    icon = Icons.Filled.People,
                    active = activeTab == ParcelAdminTab.ACCESS,
                    onClick = { activeTab = ParcelAdminTab.ACCESS },
                    modifier = Modifier.testTag("parcel_tab_access"),
                )
                ThemedHudChip(
                    label = ParcelAdminTab.TERRAFORM.label,
                    icon = Icons.Filled.Landscape,
                    active = activeTab == ParcelAdminTab.TERRAFORM,
                    onClick = { activeTab = ParcelAdminTab.TERRAFORM },
                    modifier = Modifier.testTag("parcel_tab_terraform"),
                )
                ThemedHudChip(
                    label = ParcelAdminTab.ESTATE.label,
                    icon = Icons.Filled.Gavel,
                    active = activeTab == ParcelAdminTab.ESTATE,
                    onClick = { activeTab = ParcelAdminTab.ESTATE },
                    modifier = Modifier.testTag("parcel_tab_estate"),
                )
            }

            statusText?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.linkpointPoliteStatus(),
                )
            }

            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (activeTab) {
                    ParcelAdminTab.GENERAL -> {
                        ThemedSectionTitle("Parcel Details & Media Streams")
                        val ownerLabel =
                            when (val ownerId = p.ownerId?.takeUnless { it == Messages.NULL_UUID }) {
                                null -> "—"
                                else -> knownNames[ownerId]?.takeIf { it.isNotBlank() } ?: LOADING_RESIDENT_LABEL
                            }
                        Text(
                            stringResource(R.string.settings_parcel_owner_label, ownerLabel),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            label = { Text(stringResource(R.string.settings_parcel_admin_parcel_name)) },
                            singleLine = true,
                            modifier =
                            Modifier
                                .fillMaxWidth()
                                .worldTextInputFocus(host.worldInput)
                                .testTag("parcel_name_input"),
                        )
                        OutlinedTextField(
                            value = description,
                            onValueChange = { description = it },
                            label = { Text(stringResource(R.string.settings_parcel_admin_description)) },
                            minLines = 2,
                            modifier =
                            Modifier
                                .fillMaxWidth()
                                .worldTextInputFocus(host.worldInput),
                        )
                        OutlinedTextField(
                            value = musicUrl,
                            onValueChange = { musicUrl = it },
                            label = { Text(stringResource(R.string.settings_parcel_admin_parcel_music_stream_url)) },
                            singleLine = true,
                            modifier =
                            Modifier
                                .fillMaxWidth()
                                .worldTextInputFocus(host.worldInput),
                        )
                        OutlinedTextField(
                            value = mediaUrl,
                            onValueChange = { mediaUrl = it },
                            label = { Text(stringResource(R.string.settings_parcel_admin_parcel_media_url)) },
                            singleLine = true,
                            modifier =
                            Modifier
                                .fillMaxWidth()
                                .worldTextInputFocus(host.worldInput),
                        )
                        Button(
                            onClick = {
                                host.session.updateParcelProperties(name, description, musicUrl, mediaUrl, flags)
                                statusText = "Saved parcel properties to simulator."
                            },
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("parcel_save_general"),
                        ) {
                            Text(stringResource(R.string.settings_parcel_admin_save_parcel_changes))
                        }
                    }

                    ParcelAdminTab.PERMISSIONS -> {
                        ThemedSectionTitle("Parcel Rights & Flags")
                        val flagDefs =
                            listOf(
                                ParcelFlags.ALLOW_FLY to "Allow Flying",
                                ParcelFlags.CREATE_OBJECTS to "Allow Anyone to Build",
                                ParcelFlags.CREATE_GROUP_OBJECTS to "Allow Group to Build",
                                ParcelFlags.ALLOW_ALL_OBJECT_ENTRY to "Allow Object Entry",
                                ParcelFlags.ALLOW_OTHER_SCRIPTS to "Allow Scripts (Everyone)",
                                ParcelFlags.ALLOW_GROUP_SCRIPTS to "Allow Group Scripts",
                                ParcelFlags.ALLOW_LANDMARK to "Allow Creating Landmarks",
                                ParcelFlags.ALLOW_VOICE_CHAT to "Enable Parcel Voice",
                                ParcelFlags.RESTRICT_PUSHOBJECT to "Restrict Push",
                                ParcelFlags.ALLOW_DAMAGE to "Allow Damage (Combat)",
                                ParcelFlags.USE_ACCESS_LIST to "Restrict Access to Allowed List",
                                ParcelFlags.USE_BAN_LIST to "Enforce Ban List",
                            )
                        for ((bit, label) in flagDefs) {
                            val checked = (flags and bit) != 0L
                            ThemedSwitchRow(
                                title = label,
                                checked = checked,
                                onCheckedChange = { on ->
                                    flags = if (on) (flags or bit) else (flags and bit.inv())
                                },
                            )
                        }
                        Button(
                            onClick = {
                                host.session.updateParcelProperties(name, description, musicUrl, mediaUrl, flags)
                                statusText = "Applied parcel permissions."
                            },
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("parcel_save_flags"),
                        ) {
                            Text(stringResource(R.string.settings_parcel_admin_apply_permissions))
                        }
                    }

                    ParcelAdminTab.ACCESS -> {
                        ThemedSectionTitle("Allowed & Banned Residents")
                        val fallbackUuid = remember(residentQuery) { parseFallbackUuid(residentQuery) }
                        val directoryPeople =
                            remember(gridSearch) {
                                if (gridSearch.tab == GridSearchTab.PEOPLE) gridSearch.people else emptyList()
                            }
                        val suggestions =
                            remember(
                                residentQuery,
                                directoryPeople,
                                nearbyAvatars,
                                friends,
                                knownNames,
                            ) {
                                buildResidentSuggestions(
                                    query = residentQuery,
                                    directoryPeople = directoryPeople,
                                    nearbyAvatars = nearbyAvatars,
                                    friends = friends,
                                    knownNames = knownNames,
                                    selfId = host.session.selfId,
                                )
                            }

                        fun addResidentToAccessList(
                            isBanList: Boolean,
                            agentId: UUID,
                            displayName: String?,
                        ) {
                            val resolvedName =
                                displayName
                                    ?.trim()
                                    .orEmpty()
                                    .ifBlank { knownNames[agentId].orEmpty() }
                            val entry = ParcelAccessEntry(agentId = agentId, name = resolvedName)
                            if (isBanList) {
                                host.session.updateParcelAccessList(true, (bannedList + entry).distinctBy { it.agentId })
                                statusText = "Added ${resolvedName.ifBlank { "resident" }} to Ban list."
                            } else {
                                host.session.updateParcelAccessList(false, (allowedList + entry).distinctBy { it.agentId })
                                statusText = "Added ${resolvedName.ifBlank { "resident" }} to Allowed list."
                            }
                            if (resolvedName.isBlank()) {
                                host.session.requestAvatarNames(listOf(agentId))
                            }
                            residentQuery = ""
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = residentQuery,
                                onValueChange = { residentQuery = it },
                                label = { Text(stringResource(R.string.settings_parcel_search_resident_label)) },
                                placeholder = { Text(stringResource(R.string.settings_parcel_search_resident_placeholder)) },
                                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                                trailingIcon = {
                                    if (residentQuery.isNotEmpty()) {
                                        IconButton(onClick = { residentQuery = "" }) {
                                            Icon(Icons.Filled.Clear, contentDescription = "Clear resident search")
                                        }
                                    }
                                },
                                singleLine = true,
                                modifier =
                                Modifier
                                    .weight(1f)
                                    .worldTextInputFocus(host.worldInput)
                                    .testTag("parcel_resident_search_input"),
                            )
                            OutlinedButton(
                                onClick = {
                                    val trimmed = residentQuery.trim()
                                    if (trimmed.isNotEmpty() && parseFallbackUuid(trimmed) == null) {
                                        runCatching { host.session.searchPeople(trimmed) }
                                            .onFailure { statusText = "Connect to search the resident directory." }
                                    }
                                },
                                enabled = residentQuery.trim().isNotEmpty() && fallbackUuid == null,
                                modifier =
                                Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("parcel_resident_search_button"),
                            ) {
                                Text(stringResource(R.string.settings_parcel_search_action))
                            }
                        }

                        if (gridSearch.searching && gridSearch.tab == GridSearchTab.PEOPLE && residentQuery.isNotBlank()) {
                            Text(
                                text = stringResource(R.string.settings_parcel_searching_residents),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.linkpointPoliteStatus(),
                            )
                        }

                        if (fallbackUuid != null) {
                            val resolvedFallbackName = knownNames[fallbackUuid]?.takeIf { it.isNotBlank() }
                            LaunchedEffect(fallbackUuid) {
                                if (resolvedFallbackName == null) {
                                    host.session.requestAvatarNames(listOf(fallbackUuid))
                                }
                            }
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth().testTag("parcel_resident_uuid_fallback"),
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = resolvedFallbackName ?: "Advanced UUID entry",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(
                                            onClick = { addResidentToAccessList(false, fallbackUuid, resolvedFallbackName) },
                                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp),
                                        ) { Text(stringResource(R.string.settings_parcel_admin_add_allowed)) }
                                        OutlinedButton(
                                            onClick = { addResidentToAccessList(true, fallbackUuid, resolvedFallbackName) },
                                            modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp),
                                        ) { Text(stringResource(R.string.settings_parcel_admin_ban_resident)) }
                                    }
                                }
                            }
                        } else if (suggestions.isNotEmpty()) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth().testTag("parcel_resident_suggestions"),
                            ) {
                                for (suggestion in suggestions) {
                                    Surface(
                                        shape = MaterialTheme.shapes.small,
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 10.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = suggestion.name,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    text = suggestion.source,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            OutlinedButton(
                                                onClick = { addResidentToAccessList(false, suggestion.agentId, suggestion.name) },
                                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                            ) { Text(stringResource(R.string.settings_parcel_allow_action)) }
                                            OutlinedButton(
                                                onClick = { addResidentToAccessList(true, suggestion.agentId, suggestion.name) },
                                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                            ) { Text(stringResource(R.string.settings_parcel_ban_action)) }
                                        }
                                    }
                                }
                            }
                        } else if (residentQuery.isNotBlank() && !gridSearch.searching) {
                            Text(
                                text = stringResource(R.string.settings_parcel_no_matching_residents),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        Text(stringResource(R.string.settings_parcel_admin_allowed, allowedList.size), style = MaterialTheme.typography.labelLarge)
                        for (entry in allowedList) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = resolveResidentDisplayName(entry.name, knownNames[entry.agentId]),
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                IconButton(onClick = {
                                    host.session.updateParcelAccessList(false, allowedList.filterNot { it.agentId == entry.agentId })
                                }) { Icon(Icons.Filled.Delete, contentDescription = "Remove allowed") }
                            }
                        }

                        Text(stringResource(R.string.settings_parcel_admin_banned, bannedList.size), style = MaterialTheme.typography.labelLarge)
                        for (entry in bannedList) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = resolveResidentDisplayName(entry.name, knownNames[entry.agentId]),
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                IconButton(onClick = {
                                    host.session.updateParcelAccessList(true, bannedList.filterNot { it.agentId == entry.agentId })
                                }) { Icon(Icons.Filled.Delete, contentDescription = "Unban") }
                            }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        ThemedSectionTitle("Return Objects on Parcel")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    host.session.returnParcelObjects(8L)
                                    statusText = "Requested return of non-owner objects."
                                },
                                modifier = Modifier.weight(1f).testTag("parcel_return_others"),
                            ) { Text(stringResource(R.string.settings_parcel_admin_return_others)) }
                            OutlinedButton(
                                onClick = {
                                    host.session.returnParcelObjects(4L)
                                    statusText = "Requested return of group objects."
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text(stringResource(R.string.settings_parcel_admin_return_group)) }
                        }
                    }

                    ParcelAdminTab.TERRAFORM -> {
                        ThemedSectionTitle("Terraform Brush (Around Avatar)")
                        Text(
                            stringResource(R.string.settings_parcel_admin_applies_a_second_life_modifyland),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier =
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            for (act in TerraformAction.entries) {
                                FilterChip(
                                    selected = terraformAction == act,
                                    onClick = { terraformAction = act },
                                    label = { Text(act.label) },
                                )
                            }
                        }
                        Text(
                            stringResource(
                                R.string.settings_parcel_admin_brush_size,
                                when (brushSize) {
                                    0 -> "Small"
                                    1 -> "Medium"
                                    else -> "Large"
                                },
                            ),
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Row(
                            modifier = Modifier.selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(0 to "Small", 1 to "Medium", 2 to "Large").forEach { (sz, lbl) ->
                                FilterChip(selected = brushSize == sz, onClick = { brushSize = sz }, label = { Text(lbl) })
                            }
                        }
                        ThemedLabeledSlider(
                            label = "Brush Radius",
                            value = brushRadius,
                            onValueChange = { brushRadius = it },
                            valueRange = 2f..12f,
                            unit = SliderValueUnit.METERS,
                        )
                        Button(
                            onClick = {
                                host.session.terraformLand(terraformAction, brushSize = brushSize, radiusMeters = brushRadius)
                                statusText = "Applied ${terraformAction.label} brush around avatar."
                            },
                            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("parcel_terraform_apply"),
                        ) {
                            Text(stringResource(R.string.settings_parcel_admin_apply_brush_here, terraformAction.label))
                        }
                    }

                    ParcelAdminTab.ESTATE -> {
                        EstateToolsSection(
                            host = host,
                            parcel = p,
                            onStatus = { statusText = it },
                        )
                    }
                }
            }
        }
    }
}
