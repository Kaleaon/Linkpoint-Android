package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.GroupTitle
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.tools.ContactLink
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.core.tools.Contacts
import app.linkpoint.core.tools.LinkResult
import app.linkpoint.core.tools.LinkService
import app.linkpoint.viewer.RlvaPrivacyPolicy
import app.linkpoint.viewer.RlvaPrivacyRedactor
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalTonalContainerTier
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceContainerColor
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

fun LazyListScope.contactsGroupsSection(
    host: ViewerHost,
    groups: List<GroupInfo>,
    filteredGroups: List<GroupInfo>,
    groupProfiles: Map<UUID, GroupProfile>,
    groupTitles: Map<UUID, List<GroupTitle>>,
    activeGroupId: UUID?,
    activeGroupSessions: Set<UUID>,
    groupNotices: List<GroupNotice>,
    unreadGroupNotices: Map<UUID, Int>,
    canSetGroup: Boolean,
    disconnectedMsg: String,
    searchQuery: String,
    foldHeaderIntoList: Boolean,
    onClearSearch: () -> Unit,
    onShowMessage: (String) -> Unit,
) {
    when {
        groups.isEmpty() -> {
            item(key = "contacts_groups_empty") {
                LinkpointStateBlock(
                    message = stringResource(FeatureSocialR.string.social_contacts_groups_empty),
                    modifier = if (foldHeaderIntoList) {
                        Modifier.fillMaxWidth()
                    } else {
                        Modifier.fillParentMaxSize()
                    },
                )
            }
        }

        filteredGroups.isEmpty() -> {
            item(key = "contacts_groups_filter_empty") {
                LinkpointStateBlock(
                    message = stringResource(
                        FeatureSocialR.string.social_contacts_groups_filter_empty,
                        searchQuery.trim(),
                    ),
                    actionLabel = stringResource(FeatureSocialR.string.social_contacts_clear_search),
                    onAction = onClearSearch,
                    modifier = if (foldHeaderIntoList) {
                        Modifier.fillMaxWidth()
                    } else {
                        Modifier.fillParentMaxSize()
                    },
                )
            }
        }

        else -> {
            item(key = "contacts_groups_top_spacer") {
                Spacer(modifier = Modifier.size(LocalLinkpointLook.current.densityTokens.listSpacing))
            }
            items(filteredGroups, key = { "contacts_group_${it.id}" }) { g ->
                val density = LocalLinkpointLook.current.densityTokens
                val isTagActive = g.id == activeGroupId
                val isChatActive = g.id in activeGroupSessions
                val groupNoticeCount = groupNotices.count { it.groupId == g.id }
                Box(modifier = Modifier.padding(horizontal = density.screenPadding)) {
                    GroupListCard(
                        group = g,
                        isTagActive = isTagActive,
                        isChatActive = isChatActive,
                        groupNoticeCount = groupNoticeCount,
                        memberCount = groupProfiles[g.id]?.memberCount,
                        charter = groupProfiles[g.id]?.charter,
                        roleTitle = resolveGroupRoleTitle(g.id, groupTitles, groupProfiles),
                        unreadNoticeCount = unreadGroupNotices[g.id] ?: 0,
                        canSetGroup = canSetGroup,
                        onSelectGroup = {
                            host.peopleHubTab.value = PeopleHubTab.GROUPS
                        },
                        onOpenChat = { host.groupTarget.value = g.id to g.name },
                        onToggleActiveTag = {
                            val _ = host.session.activateGroup(if (isTagActive) null else g.id)
                        },
                        onOpenRoles = {
                            host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "roles")
                            host.peopleHubTab.value = PeopleHubTab.GROUPS
                        },
                        onToggleNotices = {
                            val _ = runConnectedSessionAction(
                                session = host.session,
                                disconnectedMessage = disconnectedMsg,
                                onDisconnected = onShowMessage,
                            ) {
                                host.session.setGroupAcceptNotices(
                                    groupId = g.id,
                                    acceptNotices = !g.acceptNotices,
                                    listInProfile = g.listInProfile,
                                )
                            }
                        },
                    )
                }
            }
        }
    }
}

fun LazyListScope.contactsBlockedSection(
    host: ViewerHost,
    muteList: List<MuteEntry>,
    filteredMutes: List<MuteEntry>,
    knownNames: Map<UUID, String>,
    searchQuery: String,
    foldHeaderIntoList: Boolean,
    onCopyUuid: (UUID) -> Unit,
    onClearSearch: () -> Unit,
) {
    when {
        muteList.isEmpty() -> {
            item(key = "contacts_blocked_empty") {
                LinkpointStateBlock(
                    message = stringResource(FeatureSocialR.string.social_contacts_blocked_empty),
                    modifier = if (foldHeaderIntoList) {
                        Modifier.fillMaxWidth()
                    } else {
                        Modifier.fillParentMaxSize()
                    },
                )
            }
        }

        filteredMutes.isEmpty() -> {
            item(key = "contacts_blocked_filter_empty") {
                LinkpointStateBlock(
                    message = stringResource(
                        FeatureSocialR.string.social_contacts_blocked_filter_empty,
                        searchQuery.trim(),
                    ),
                    actionLabel = stringResource(FeatureSocialR.string.social_contacts_clear_search),
                    onAction = onClearSearch,
                    modifier = if (foldHeaderIntoList) {
                        Modifier.fillMaxWidth()
                    } else {
                        Modifier.fillParentMaxSize()
                    },
                )
            }
        }

        else -> {
            item(key = "contacts_blocked_top_spacer") {
                Spacer(modifier = Modifier.size(LocalLinkpointLook.current.densityTokens.listSpacing))
            }
            items(
                filteredMutes,
                key = { entry -> "contacts_mute_${entry.type.code}_${entry.id}_${entry.name}" },
            ) { entry ->
                val density = LocalLinkpointLook.current.densityTokens
                val displayName = entry.name.ifBlank { knownNames[entry.id] ?: "—" }
                Box(modifier = Modifier.padding(horizontal = density.screenPadding)) {
                    MuteEntryCard(
                        entry = entry,
                        displayName = displayName,
                        onCopyUuid = onCopyUuid,
                        onUnblock = { host.session.unmuteEntry(entry) },
                        onToggleFlag = { flag ->
                            host.session.muteEntity(
                                id = entry.id,
                                name = entry.name,
                                isObject = entry.type == MuteType.OBJECT,
                                flags = toggleMutePropertyFlag(entry.flags, flag),
                                muteType = entry.type,
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun ContactEditorCreatePicker(
    host: ViewerHost,
    candidates: List<AddContactCandidate>,
    privacyPolicy: RlvaPrivacyPolicy,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    selectedUuidInput: String,
    onSelectCandidate: (AddContactCandidate) -> Unit,
) {
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val nearby by host.visibleNearby.collectAsStateWithLifecycle()
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val gridSearch by host.session.gridSearch.collectAsStateWithLifecycle()
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val contentCs = MaterialTheme.colorScheme

    LaunchedEffect(searchQuery, privacyPolicy.canShowNames, connectionState) {
        if (privacyPolicy.hideNames || connectionState != ConnectionState.CONNECTED) return@LaunchedEffect
        val trimmed = searchQuery.trim()
        if (trimmed.length >= 2) {
            delay(250)
            try {
                host.session.searchPeople(trimmed)
            } catch (e: CancellationException) {
                throw e
            } catch (_: IllegalStateException) {
                // Session disconnected while debounce was pending; keep local suggestions.
            }
        }
    }

    val residentSourceLabels = residentSuggestionSourceLabels()
    val trimmedSearch = searchQuery.trim()
    val visibleCandidates =
        remember(
            trimmedSearch,
            candidates,
            gridSearch.people,
            nearby,
            friends,
            knownNames,
            host.session.selfId,
            residentSourceLabels,
            privacyPolicy,
        ) {
            if (privacyPolicy.hideNames) {
                emptyList()
            } else if (trimmedSearch.isEmpty()) {
                candidates.take(8)
            } else {
                val merged = LinkedHashMap<UUID, AddContactCandidate>()
                buildResidentSuggestions(
                    query = trimmedSearch,
                    directoryPeople = gridSearch.people,
                    nearbyAvatars = nearby,
                    friends = friends,
                    knownNames = knownNames,
                    selfId = host.session.selfId,
                    sourceLabels = residentSourceLabels,
                ).forEach { suggestion ->
                    val redactedName = RlvaPrivacyRedactor.redactResidentName(suggestion.name, privacyPolicy)
                    val _ = merged.putIfAbsent(
                        suggestion.agentId,
                        AddContactCandidate(
                            id = suggestion.agentId,
                            name = redactedName,
                            sourceLabel = suggestion.source,
                        ),
                    )
                }
                candidates
                    .filter { it.name.contains(trimmedSearch, ignoreCase = true) }
                    .forEach { candidate ->
                        val _ = merged.putIfAbsent(candidate.id, candidate)
                    }
                merged.values.take(12)
            }
        }

    Text(
        text = stringResource(FeatureSocialR.string.social_contacts_add_dialog_hint),
        style = MaterialTheme.typography.bodySmall,
        color = contentCs.onSurfaceVariant,
    )
    if (privacyPolicy.hideNames) {
        ThemedInlineStatusBanner(
            message = stringResource(FeatureSocialR.string.social_contacts_add_rlva_hidden),
            tone = StatusBadgeTone.WARNING,
            textStyle = MaterialTheme.typography.bodySmall,
            liveRegionMode = LiveRegionMode.Polite,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("add_contact_rlva_hidden_banner"),
        )
    } else {
        ThemedSearchTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            label = { Text(stringResource(FeatureSocialR.string.social_contacts_add_search_label)) },
            placeholder = { Text(stringResource(FeatureSocialR.string.social_contacts_add_search_placeholder)) },
            leadingIcon = {
                Icon(
                    imageVector = LinkpointIcons.Action.Search,
                    contentDescription = null,
                )
            },
            trailingIcon = if (searchQuery.isNotEmpty()) {
                {
                    ThemedIconButton(
                        onClick = { onSearchQueryChange("") },
                        modifier = Modifier
                            .defaultMinSize(48.dp, 48.dp)
                            .testTag("add_contact_search_clear"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.ClearInput,
                            contentDescription = stringResource(FeatureSocialR.string.social_contacts_add_search_clear_cd),
                        )
                    }
                }
            } else {
                null
            },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("add_contact_search_input"),
        )
        if (visibleCandidates.isNotEmpty()) {
            ThemedSectionTitle(
                title = stringResource(FeatureSocialR.string.social_contacts_add_pick_section),
                fillMaxWidth = true,
            )
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
                for (candidate in visibleCandidates) {
                    val isSelected = selectedUuidInput.trim().equals(candidate.id.toString(), ignoreCase = true)
                    val look = LocalLinkpointLook.current
                    val requestedContainerColor = if (isSelected) contentCs.primaryContainer else contentCs.surfaceContainerLow
                    val resolvedContainerColor = resolveThemedSurfaceContainerColor(
                        look = look,
                        colorScheme = contentCs,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = requestedContainerColor,
                        parentTonalTier = LocalTonalContainerTier.current,
                    )
                    ThemedSurface(
                        onClick = { onSelectCandidate(candidate) },
                        selected = isSelected,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = requestedContainerColor,
                        borderColor = if (isSelected) contentCs.primary else null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics { role = Role.Button }
                            .testTagForPersonId("add_contact_candidate", candidate.id),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                        look = look,
                                        defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
                                        containerColor = resolvedContainerColor,
                                    ),
                                    vertical = LocalLinkpointDensity.current.rowVerticalPadding,
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = candidate.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = candidate.sourceLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isSelected) contentCs.onPrimaryContainer else contentCs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (isSelected) {
                                Icon(
                                    imageVector = LinkpointIcons.Status.Confirm,
                                    contentDescription = null,
                                    tint = contentCs.onPrimaryContainer,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        } else if (trimmedSearch.isNotEmpty()) {
            ThemedInlineStatusBanner(
                message = stringResource(FeatureSocialR.string.social_contacts_add_search_empty),
                tone = StatusBadgeTone.NEUTRAL,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("add_contact_search_empty_status"),
            )
        }
    }
}

@Composable
fun ContactEditorSetsAndLinksSection(
    host: ViewerHost,
    sets: List<ContactSet>,
    showSetsSelector: Boolean,
    selectedSetIds: Set<String>,
    onToggleSet: (String) -> Unit,
    links: List<ContactLink>,
    onLinksChange: (List<ContactLink>) -> Unit,
) {
    val context = LocalContext.current
    val density = LocalLinkpointLook.current.densityTokens
    var service by remember { mutableStateOf(LinkService.TELEGRAM) }
    var linkInput by remember { mutableStateOf("") }
    var linkError by remember { mutableStateOf<String?>(null) }

    if (showSetsSelector) {
        ThemedSectionTitle(
            title = stringResource(FeatureSocialR.string.social_contacts_sets_label),
            fillMaxWidth = true,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            for (set in sets) {
                ThemedChip(
                    label = set.name,
                    checked = set.id in selectedSetIds,
                    onClick = { onToggleSet(set.id) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("contact_editor_set_${set.id}"),
                )
            }
        }
    }

    ThemedSectionTitle(
        title = stringResource(FeatureSocialR.string.shell_more_links),
        fillMaxWidth = true,
    )
    for ((index, link) in links.withIndex()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${stringResource(link.service.labelRes())}: ${link.label}",
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            ThemedButton(
                onClick = { onLinksChange(links - link) },
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("contact_editor_remove_link_$index"),
            ) {
                Text(stringResource(FeatureSocialR.string.shell_more_remove))
            }
        }
    }
    val linkServiceEntries = LinkService.entries.map { s ->
        SubViewEntry(
            id = s.name.lowercase(),
            label = stringResource(s.labelRes()),
        )
    }
    ThemedSegmentedSubViewBar(
        entries = linkServiceEntries,
        selectedId = service.name.lowercase(),
        onSelect = { id ->
            LinkService.entries.firstOrNull { it.name.lowercase() == id }?.let { service = it }
        },
        compact = true,
        hideOnLcars = false,
        testTagProvider = { entry -> "contact_link_service_${entry.id}" },
    )
    ThemedTextField(
        value = linkInput,
        onValueChange = {
            linkInput = it
            linkError = null
        },
        label = { Text(stringResource(FeatureSocialR.string.shell_more_username_id_or_address)) },
        singleLine = true,
        isError = linkError != null,
        errorMessage = linkError,
        supportingText = {
            linkError?.let {
                Text(it, modifier = Modifier.linkpointPoliteStatus())
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .worldTextInputFocus(host.worldInput)
            .testTag("contact_editor_link_input"),
    )
    ThemedButton(
        onClick = {
            when (val result = Contacts.normalizeLink(service, linkInput)) {
                is LinkResult.Ok -> {
                    onLinksChange(links.filter { it.service != service } + result.link)
                    linkInput = ""
                    linkError = null
                }

                is LinkResult.Error -> linkError = result.formatLocalized(context)
            }
        },
        variant = ThemedButtonVariant.OUTLINED,
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag("contact_editor_add_link_button"),
    ) {
        Text(stringResource(FeatureSocialR.string.shell_more_add_link))
    }
}
