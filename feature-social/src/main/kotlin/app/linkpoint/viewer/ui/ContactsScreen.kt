package app.linkpoint.viewer.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.RecentPerson
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.tools.Contact
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.core.tools.Contacts
import app.linkpoint.core.tools.LinkResult
import app.linkpoint.core.tools.LinkService
import app.linkpoint.viewer.RlvaPrivacyRedactor
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.HeadStyle
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.ArtDecoRuleHeaderDivider
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ManualUuidDisclosure
import app.linkpoint.viewer.ui.components.MovableFoldableHeaderList
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointHeaderTitleSemantics
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

data class AddContactCandidate(
    val id: UUID,
    val name: String,
    val sourceLabel: String,
)

fun buildUnsavedContactCandidates(
    friends: List<Friend>,
    recentPeople: List<RecentPerson>,
    savedContactIds: Set<String>,
    knownNames: Map<UUID, String>,
    selfId: UUID?,
    friendLabel: String,
    recentLabel: String,
    locale: Locale = Locale.getDefault(),
): List<AddContactCandidate> {
    val seen = HashSet<UUID>()
    val candidates = ArrayList<AddContactCandidate>()
    for (friend in friends) {
        if (friend.id == selfId || friend.id.toString() in savedContactIds || !seen.add(friend.id)) continue
        val resolvedName = friend.name?.trim()?.takeIf { it.isNotEmpty() }
            ?: knownNames[friend.id]?.trim()?.takeIf { it.isNotEmpty() }
            ?: continue
        candidates += AddContactCandidate(id = friend.id, name = resolvedName, sourceLabel = friendLabel)
    }
    for (recent in recentPeople) {
        if (recent.id == selfId || recent.id.toString() in savedContactIds || !seen.add(recent.id)) continue
        val resolvedName = recent.name?.trim()?.takeIf { it.isNotEmpty() }
            ?: knownNames[recent.id]?.trim()?.takeIf { it.isNotEmpty() }
            ?: continue
        candidates += AddContactCandidate(id = recent.id, name = resolvedName, sourceLabel = recentLabel)
    }
    return candidates.sortedWith(
        compareBy<AddContactCandidate, String>(LocaleFormatters.stringComparator(locale = locale)) { it.name }
            .thenBy { it.id.toString() },
    )
}

fun matchesContactQuery(
    contact: Contact,
    displayName: String,
    setNames: List<String>,
    query: String,
): Boolean {
    val q = query.trim()
    if (q.isEmpty()) return true
    return contact.name.contains(q, ignoreCase = true) ||
        displayName.contains(q, ignoreCase = true) ||
        contact.note.contains(q, ignoreCase = true) ||
        contact.links.any { link ->
            link.label.contains(q, ignoreCase = true) ||
                link.url?.contains(q, ignoreCase = true) == true
        } ||
        setNames.any { it.contains(q, ignoreCase = true) }
}

fun matchesMuteEntryQuery(
    entry: MuteEntry,
    displayName: String,
    typeLabel: String,
    query: String,
): Boolean {
    val q = query.trim()
    if (q.isEmpty()) return true
    return displayName.contains(q, ignoreCase = true) ||
        entry.name.contains(q, ignoreCase = true) ||
        typeLabel.contains(q, ignoreCase = true) ||
        entry.id.toString().contains(q, ignoreCase = true)
}

@Composable
fun ContactsScreen(
    host: ViewerHost,
    showSubViewFilterBar: Boolean = false,
) {
    val contacts by host.contacts.collectAsStateWithLifecycle()
    val contactSetState by host.contactSetState.collectAsStateWithLifecycle()
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val recentPeople by host.session.recentPeople.collectAsStateWithLifecycle()
    LaunchedEffect(host) {
        host.ensureRecentPeopleHydrated()
    }
    val groups by host.session.groups.collectAsStateWithLifecycle()
    val groupProfiles by host.session.groupProfiles.collectAsStateWithLifecycle()
    val groupTitles by host.session.groupTitles.collectAsStateWithLifecycle()
    val activeGroupId by host.session.activeGroupId.collectAsStateWithLifecycle()
    val activeGroupSessions by host.session.activeGroupSessions.collectAsStateWithLifecycle()
    val groupNotices by host.session.groupNotices.collectAsStateWithLifecycle()
    val groupChat by host.session.groupChat.collectAsStateWithLifecycle()
    val chatUnread by host.session.chatUnreadState.collectAsStateWithLifecycle()
    val unreadGroupNotices by host.session.unreadGroupNoticeCounts.collectAsStateWithLifecycle()
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connectionState == ConnectionState.CONNECTED
    val muteList by host.session.muteList.collectAsStateWithLifecycle()
    val mutedIds by host.session.mutedIds.collectAsStateWithLifecycle()
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_CONTACTS] ?: "friends"
    HydrateMissingGroupProfilesEffect(
        groups = groups,
        profiles = groupProfiles,
        isConnected = isConnected,
        enabled = activeSubView == "groups",
        sessionKey = host.session,
    ) { groupId ->
        host.session.requestGroupProfile(groupId)
    }

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var editing by remember { mutableStateOf<Contact?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }

    val ctx = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val hostSnack = LocalSnackbarHostState.current
    val fallbackSnack = remember { SnackbarHostState() }
    val snack = hostSnack ?: fallbackSnack
    val density = LocalLinkpointLook.current.densityTokens
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val activeLocale = LocalConfiguration.current.locales.get(0)
        ?: Locale.getDefault()

    Box(Modifier.fillMaxSize()) {
        ResponsiveScreenContainer(
            modifier = Modifier.fillMaxSize(),
            contentModifier = Modifier.testTag("contacts_screen_content"),
            contentPadding = PaddingValues(),
        ) {
            val e = editing
            if (e != null) {
                ContactEditor(
                    c = e,
                    onSave = {
                        host.saveContact(it)
                        editing = null
                    },
                    onCancel = { editing = null },
                )
            } else {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val imeBottomPx = WindowInsets.ime.getBottom(LocalDensity.current)
                    val foldHeaderIntoList = LocalWindowLayoutClass.current.isCompactHeight ||
                        imeBottomPx > 0 ||
                        shouldFoldSearchFilterHeaderIntoList(
                            availableHeight = maxHeight,
                            effectiveFontScale = currentEffectiveFontScale(),
                        )
                    val friendsListState = rememberLazyListState()
                    val groupsListState = rememberLazyListState()
                    val blockedListState = rememberLazyListState()
                    val activeListState = when (activeSubView) {
                        "groups" -> groupsListState
                        "blocked" -> blockedListState
                        else -> friendsListState
                    }
                    val activeListTestTag = when (activeSubView) {
                        "groups" -> "contacts_groups_list"
                        "blocked" -> "contacts_blocked_list"
                        else -> "contacts_friends_list"
                    }
                    val activeContentPadding = when (activeSubView) {
                        "groups", "blocked" -> PaddingValues(
                            bottom = LocalShellOverlayInsets.current.calculateBottomPadding() + density.sectionSpacing,
                        )

                        else -> PaddingValues(
                            bottom = LocalShellOverlayInsets.current.calculateBottomPadding(),
                        )
                    }
                    val activeVerticalArrangement = when (activeSubView) {
                        "groups", "blocked" -> Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing)
                        else -> Arrangement.Top
                    }

                    val filteredGroups = if (activeSubView == "groups") {
                        remember(
                            groups,
                            searchQuery,
                            activeGroupId,
                            activeGroupSessions,
                            groupChat,
                            groupNotices,
                            chatUnread.groupCounts,
                            unreadGroupNotices,
                            activeLocaleTags,
                            activeLocale,
                        ) {
                            GroupListSortFilter.filterAndSort(
                                groups = groups,
                                query = searchQuery,
                                sortMode = GroupListSortMode.ALPHABETICAL,
                                activeGroupId = activeGroupId,
                                pinActiveGroup = true,
                                activeSessions = activeGroupSessions,
                                groupChat = groupChat,
                                groupNotices = groupNotices,
                                unreadChatCounts = chatUnread.groupCounts,
                                unreadNoticeCounts = unreadGroupNotices,
                                locale = activeLocale,
                            )
                        }
                    } else {
                        emptyList()
                    }
                    val disconnectedMsg = stringResource(UiComponentsR.string.shell_reconnecting_action_unavailable)
                    val canSetGroup = if (activeSubView == "groups") rememberRlvaCanSetGroup(host) else true

                    val filteredMutes = if (activeSubView == "blocked") {
                        remember(muteList, knownNames, searchQuery, activeLocaleTags, activeLocale) {
                            val comparator = LocaleFormatters.stringComparator(locale = activeLocale)
                            muteList
                                .filter { entry ->
                                    val displayName = entry.name.ifBlank { knownNames[entry.id] ?: "—" }
                                    val typeLabel = ctx.getString(entry.type.labelRes())
                                    matchesMuteEntryQuery(entry, displayName, typeLabel, searchQuery)
                                }
                                .sortedWith(
                                    compareBy<MuteEntry, String>(comparator) { entry ->
                                        entry.name.ifBlank { knownNames[entry.id] ?: "—" }
                                    }.thenBy { it.id.toString() },
                                )
                        }
                    } else {
                        emptyList()
                    }
                    val onCopyUuid: (UUID) -> Unit = { uuid ->
                        val uuidText = uuid.toString()
                        val copiedLabel = ctx.getString(FeatureSocialR.string.commerce_upload_notice_copied_uuid).format(uuidText)
                        val _ = scope.launch {
                            clipboard.setClipEntry(
                                ClipData.newPlainText("uuid", uuidText).toClipEntry(),
                            )
                            val _ = snack.showSnackbar(copiedLabel)
                        }
                    }

                    val sortedContacts = if (activeSubView != "groups" && activeSubView != "blocked") {
                        remember(contacts, activeLocaleTags, activeLocale) {
                            contacts.sortedWith(
                                compareBy<Contact, String>(
                                    LocaleFormatters.stringComparator(locale = activeLocale),
                                ) { it.name }.thenBy { it.id },
                            )
                        }
                    } else {
                        emptyList()
                    }
                    val filteredContacts = if (activeSubView != "groups" && activeSubView != "blocked") {
                        remember(sortedContacts, contactSetState, mutedIds, searchQuery) {
                            sortedContacts.filter { c ->
                                val contactUuid = contactIdentityUuid(c.id)
                                val blocked = contactUuid != null && contactUuid in mutedIds
                                val resolvedSet = ContactSets.resolve(contactSetState, contactUuid, isBlocked = blocked)
                                val displayName = resolvedSet.displayName(c.name)
                                matchesContactQuery(
                                    contact = c,
                                    displayName = displayName,
                                    setNames = if (blocked) emptyList() else resolvedSet.sets.map { it.name },
                                    query = searchQuery,
                                )
                            }
                        }
                    } else {
                        emptyList()
                    }

                    MovableFoldableHeaderList(
                        foldHeaderIntoList = foldHeaderIntoList,
                        modifier = Modifier.fillMaxSize(),
                        headerKey = "contacts_directory_header",
                        listState = activeListState,
                        listModifier = {
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .testTag(activeListTestTag)
                        },
                        contentPadding = activeContentPadding,
                        verticalArrangement = activeVerticalArrangement,
                        headerContent = {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                if (showSubViewFilterBar) {
                                    PeopleSubScreenFilterStrip(
                                        host = host,
                                        screenKey = ScreenSubViewRegistry.SCREEN_CONTACTS,
                                    )
                                }
                                ContactsDirectoryHeader(
                                    host = host,
                                    searchQuery = searchQuery,
                                    onSearchQueryChange = { searchQuery = it },
                                    onAddContactClick = { showAddDialog = true },
                                )
                                ThemedHorizontalDivider()
                            }
                        },
                    ) {
                        when (activeSubView) {
                            "groups" -> {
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
                                                onAction = { searchQuery = "" },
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
                                            Spacer(modifier = Modifier.size(density.listSpacing))
                                        }
                                        items(filteredGroups, key = { "contacts_group_${it.id}" }) { g ->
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
                                                            onDisconnected = { msg ->
                                                                val _ = scope.launch { val _ = snack.showSnackbar(msg) }
                                                            },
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

                            "blocked" -> {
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
                                                onAction = { searchQuery = "" },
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
                                            Spacer(modifier = Modifier.size(density.listSpacing))
                                        }
                                        items(
                                            filteredMutes,
                                            key = { entry -> "contacts_mute_${entry.type.code}_${entry.id}_${entry.name}" },
                                        ) { entry ->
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

                            else -> {
                                when {
                                    contacts.isEmpty() -> {
                                        item(key = "contacts_friends_empty") {
                                            LinkpointStateBlock(
                                                message = stringResource(FeatureSocialR.string.social_contacts_empty_hint),
                                                actionLabel = stringResource(FeatureSocialR.string.social_contacts_add_contact),
                                                onAction = { showAddDialog = true },
                                                modifier = if (foldHeaderIntoList) {
                                                    Modifier.fillMaxWidth()
                                                } else {
                                                    Modifier.fillParentMaxSize()
                                                },
                                            )
                                        }
                                    }

                                    filteredContacts.isEmpty() -> {
                                        item(key = "contacts_friends_filter_empty") {
                                            LinkpointStateBlock(
                                                message = stringResource(
                                                    FeatureSocialR.string.social_contacts_filter_empty,
                                                    searchQuery.trim(),
                                                ),
                                                actionLabel = stringResource(FeatureSocialR.string.social_contacts_clear_search),
                                                onAction = { searchQuery = "" },
                                                modifier = if (foldHeaderIntoList) {
                                                    Modifier.fillMaxWidth()
                                                } else {
                                                    Modifier.fillParentMaxSize()
                                                },
                                            )
                                        }
                                    }

                                    else -> {
                                        items(filteredContacts, key = { it.id }) { c ->
                                            val contactUuid = remember(c.id) { contactIdentityUuid(c.id) }
                                            val blocked = contactUuid != null && contactUuid in mutedIds
                                            val resolvedSet = ContactSets.resolve(contactSetState, contactUuid, isBlocked = blocked)
                                            val displayName = resolvedSet.displayName(c.name)
                                            SafeListItem(
                                                headlineContent = {
                                                    Text(displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                },
                                                supportingContent = {
                                                    Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2)) {
                                                        Text(
                                                            text = listOf(
                                                                if (resolvedSet.hasAlias) c.name else null,
                                                                c.note.takeIf { it.isNotBlank() },
                                                                c.links.joinToString(", ") { it.label }.takeIf { it.isNotBlank() },
                                                            ).filterNotNull().joinToString(" · ").ifBlank {
                                                                stringResource(FeatureSocialR.string.social_contacts_no_note_or_links)
                                                            },
                                                            maxLines = 2,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                        if (!blocked && resolvedSet.sets.isNotEmpty()) {
                                                            FlowRow(
                                                                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                                                                verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
                                                            ) {
                                                                for (set in resolvedSet.sets.take(3)) {
                                                                    ContactSetBadge(
                                                                        set = set,
                                                                        modifier = Modifier.testTagForContactId("contact_set_badge", c.id, set.id),
                                                                    )
                                                                }
                                                            }
                                                        }
                                                    }
                                                },
                                                bottomContent = {
                                                    ThemedFlowActionRow(
                                                        horizontalSpacing = 0.dp,
                                                        verticalSpacing = 2.dp,
                                                        itemVerticalAlignment = Alignment.CenterVertically,
                                                    ) {
                                                        if (contactUuid != null) {
                                                            ThemedIconButton(
                                                                onClick = { host.imTarget.value = contactUuid to c.name },
                                                                modifier = Modifier
                                                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                                    .testTagForContactId("contact_im", c.id),
                                                            ) {
                                                                Icon(
                                                                    LinkpointIcons.Comms.Chat,
                                                                    contentDescription = stringResource(
                                                                        FeatureSocialR.string.social_contacts_send_im_cd,
                                                                        c.name,
                                                                    ),
                                                                )
                                                            }
                                                            ThemedIconButton(
                                                                onClick = { host.openProfile(contactUuid, c.name) },
                                                                modifier = Modifier
                                                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                                    .testTagForContactId("contact_open_profile", c.id),
                                                            ) {
                                                                Icon(
                                                                    LinkpointIcons.Avatar.Profile,
                                                                    contentDescription = stringResource(
                                                                        FeatureSocialR.string.social_contacts_open_profile_cd,
                                                                        c.name,
                                                                    ),
                                                                )
                                                            }
                                                        }
                                                        ThemedIconButton(
                                                            onClick = { editing = c },
                                                            modifier = Modifier
                                                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                                .testTagForContactId("contact_edit", c.id),
                                                        ) {
                                                            Icon(
                                                                LinkpointIcons.Action.Edit,
                                                                contentDescription = stringResource(
                                                                    FeatureSocialR.string.social_contacts_edit_cd,
                                                                    c.name,
                                                                ),
                                                            )
                                                        }
                                                        ThemedIconButton(
                                                            onClick = {
                                                                val removed = c
                                                                host.deleteContact(removed.id)
                                                                val msg = ctx.getString(
                                                                    FeatureSocialR.string.shell_more_contact_deleted_undo,
                                                                    removed.name,
                                                                )
                                                                val undoLabel = ctx.getString(UiComponentsR.string.shell_undo_action)
                                                                val _ = scope.launch {
                                                                    showUndoSnackbar(snack, msg, undoLabel) {
                                                                        host.saveContact(removed)
                                                                    }
                                                                }
                                                            },
                                                            modifier = Modifier
                                                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                                .testTagForContactId("contact_delete", c.id),
                                                        ) {
                                                            Icon(
                                                                LinkpointIcons.Action.Trash,
                                                                contentDescription = stringResource(
                                                                    FeatureSocialR.string.social_contacts_delete_cd,
                                                                    c.name,
                                                                ),
                                                            )
                                                        }
                                                    }
                                                },
                                                role = Role.Button,
                                                onClick = { editing = c },
                                            )
                                            ThemedFlowActionRow(
                                                modifier = Modifier.padding(
                                                    start = density.screenPadding,
                                                    end = density.screenPadding,
                                                    bottom = density.listSpacing,
                                                ),
                                                horizontalSpacing = density.listSpacing,
                                                verticalSpacing = density.listSpacing,
                                            ) {
                                                for (l in c.links.filter { it.url != null }) {
                                                    ThemedChip(
                                                        onClick = {
                                                            // Only validated http(s) links are ever stored, so this cannot open anything else.
                                                            val intent = Intent(
                                                                Intent.ACTION_VIEW,
                                                                checkNotNull(l.url).toUri(),
                                                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                            try {
                                                                ctx.startActivity(intent)
                                                            } catch (_: ActivityNotFoundException) {
                                                                val msg = ctx.getString(FeatureSocialR.string.contacts_open_link_failed)
                                                                val _ = scope.launch { val _ = snack.showSnackbar(msg) }
                                                            } catch (_: SecurityException) {
                                                                val msg = ctx.getString(FeatureSocialR.string.contacts_open_link_failed)
                                                                val _ = scope.launch { val _ = snack.showSnackbar(msg) }
                                                            }
                                                        },
                                                        label = { Text(l.label) },
                                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                                    )
                                                }
                                                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (hostSnack == null) {
            LinkpointSnackbarHost(
                hostState = fallbackSnack,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }

    if (showAddDialog) {
        val friendLabel = stringResource(FeatureSocialR.string.social_people_badge_friend)
        val recentLabel = stringResource(FeatureSocialR.string.social_people_hub_tab_recent)
        val savedIds = remember(contacts) { contacts.mapTo(HashSet(contacts.size)) { it.id } }
        val candidates = remember(friends, recentPeople, savedIds, knownNames, host.session.selfId, friendLabel, recentLabel, activeLocale) {
            buildUnsavedContactCandidates(
                friends = friends,
                recentPeople = recentPeople,
                savedContactIds = savedIds,
                knownNames = knownNames,
                selfId = host.session.selfId,
                friendLabel = friendLabel,
                recentLabel = recentLabel,
                locale = activeLocale,
            )
        }
        AddContactDialog(
            host = host,
            candidates = candidates,
            existingContactsById = remember(contacts) { contacts.associateBy { it.id } },
            onDismiss = { showAddDialog = false },
            onSave = { contact ->
                host.saveContact(contact)
                showAddDialog = false
                if (activeSubView != "friends") {
                    host.subViews.select(ScreenSubViewRegistry.SCREEN_CONTACTS, "friends")
                }
            },
        )
    }
}

@Composable
private fun ContactsDirectoryHeader(
    host: ViewerHost,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onAddContactClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedSearchTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            label = { Text(stringResource(FeatureSocialR.string.social_contacts_search_label)) },
            placeholder = { Text(stringResource(FeatureSocialR.string.social_contacts_search_placeholder)) },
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
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("contacts_search_clear"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Close,
                            contentDescription = stringResource(FeatureSocialR.string.social_contacts_clear_search),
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
                .testTag("contacts_search_input"),
        )
        ThemedButton(
            onClick = onAddContactClick,
            variant = ThemedButtonVariant.TONAL,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("contacts_add_button"),
        ) {
            Icon(LinkpointIcons.Action.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
            Text(stringResource(FeatureSocialR.string.social_contacts_add_contact))
        }
    }
}

@Composable
private fun AddContactDialog(
    host: ViewerHost,
    candidates: List<AddContactCandidate>,
    existingContactsById: Map<String, Contact>,
    onDismiss: () -> Unit,
    onSave: (Contact) -> Unit,
) {
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val nearby by host.visibleNearby.collectAsStateWithLifecycle()
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val gridSearch by host.session.gridSearch.collectAsStateWithLifecycle()
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val privacyPolicy = remember(rlvaEnabled, rlvaRestrictions) {
        RlvaPrivacyRedactor.resolve(rlvaEnabled, host.session.rlva)
    }

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var nameInput by rememberSaveable { mutableStateOf("") }
    var uuidInput by rememberSaveable { mutableStateOf("") }
    var noteInput by rememberSaveable { mutableStateOf("") }
    var showManualUuid by rememberSaveable { mutableStateOf(false) }
    var nameError by remember { mutableStateOf<String?>(null) }
    var uuidError by remember { mutableStateOf<String?>(null) }

    val emptyNameError = stringResource(FeatureSocialR.string.social_contacts_add_error_empty_name)
    val invalidUuidError = stringResource(FeatureSocialR.string.social_contacts_add_error_invalid_uuid)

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

    ThemedDialog(
        title = stringResource(FeatureSocialR.string.social_contacts_add_dialog_title),
        onDismissRequest = onDismiss,
        confirmButton = {
            ThemedButton(
                onClick = {
                    val trimmedName = nameInput.trim()
                    val parsedUuid = parseFallbackUuid(uuidInput)
                    var hasError = false
                    if (trimmedName.isEmpty()) {
                        nameError = emptyNameError
                        hasError = true
                    }
                    if (parsedUuid == null) {
                        uuidError = invalidUuidError
                        hasError = true
                    }
                    if (hasError || parsedUuid == null) return@ThemedButton

                    val now = System.currentTimeMillis()
                    val idStr = parsedUuid.toString()
                    val existing = existingContactsById[idStr]
                    onSave(
                        Contact(
                            id = idStr,
                            name = trimmedName.take(120),
                            note = noteInput.trim().take(Contacts.MAX_NOTE),
                            links = existing?.links.orEmpty(),
                            savedAt = existing?.savedAt ?: now,
                            updatedAt = now,
                        ),
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("add_contact_save_button"),
            ) {
                Text(stringResource(FeatureSocialR.string.shell_bug_report_save))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("add_contact_cancel_button"),
            ) {
                Text(stringResource(FeatureSocialR.string.shell_login_cancel))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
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
                    onValueChange = { searchQuery = it },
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
                                onClick = { searchQuery = "" },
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
                            val isSelected = uuidInput.trim().equals(candidate.id.toString(), ignoreCase = true)
                            ThemedSurface(
                                onClick = {
                                    nameInput = candidate.name
                                    uuidInput = candidate.id.toString()
                                    nameError = null
                                    uuidError = null
                                },
                                role = ThemedSurfaceRole.CARD,
                                containerColor = if (isSelected) contentCs.primaryContainer else contentCs.surfaceContainerLow,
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
                                            horizontal = LocalLinkpointDensity.current.screenPadding,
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
            ThemedTextField(
                value = noteInput,
                onValueChange = { noteInput = it.take(Contacts.MAX_NOTE) },
                label = { Text(stringResource(FeatureSocialR.string.social_contacts_add_note_label)) },
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("add_contact_note_input"),
            )
            ManualUuidDisclosure(
                expanded = showManualUuid,
                onExpandedChange = { showManualUuid = it },
                hasError = nameError != null || uuidError != null,
                toggleTestTag = "add_contact_manual_uuid_toggle",
            ) {
                ThemedTextField(
                    value = nameInput,
                    onValueChange = {
                        nameInput = it
                        nameError = null
                    },
                    label = { Text(stringResource(FeatureSocialR.string.social_contacts_add_name_label)) },
                    singleLine = true,
                    isError = nameError != null,
                    errorMessage = nameError,
                    supportingText = {
                        nameError?.let { Text(it, modifier = Modifier.linkpointPoliteStatus()) }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("add_contact_name_input"),
                )
                ThemedTextField(
                    value = uuidInput,
                    onValueChange = {
                        uuidInput = it
                        uuidError = null
                    },
                    label = { Text(stringResource(FeatureSocialR.string.social_contacts_add_uuid_label)) },
                    singleLine = true,
                    isError = uuidError != null,
                    errorMessage = uuidError,
                    supportingText = {
                        uuidError?.let { Text(it, modifier = Modifier.linkpointPoliteStatus()) }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("add_contact_uuid_input"),
                )
            }
        }
    }
}

@Composable
fun ContactEditor(
    c: Contact,
    onSave: (Contact) -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    var note by remember { mutableStateOf(c.note) }
    var links by remember { mutableStateOf(c.links) }
    var service by remember { mutableStateOf(LinkService.TELEGRAM) }
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val density = LocalLinkpointLook.current.densityTokens
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(density.screenPadding)
            .shellOverlayBottomPadding(),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        val pack = LocalLinkpointLayout.current
        val cs = MaterialTheme.colorScheme
        val contactHeaderStyle = LookResolver.resolveScreenHeaderStyle(
            layout = pack,
            colorScheme = cs,
            typography = MaterialTheme.typography,
            accentColor = cs.primary,
            extra = LocalLinkpoint.current,
            highContrast = LocalLinkpointLook.current.highContrast,
        )
        val formattedContactName = contactHeaderStyle.formatTitle(c.name)
        Text(
            text = formattedContactName,
            style = contactHeaderStyle.titleStyle,
            modifier = Modifier.linkpointHeaderTitleSemantics(
                rawTitle = c.name,
                formattedTitle = formattedContactName,
            ),
        )
        if (pack.look.head == HeadStyle.RULE) {
            ArtDecoRuleHeaderDivider(
                modifier = Modifier.testTag("contact_detail_art_deco_divider"),
            )
        }
        ThemedTextField(
            value = note,
            onValueChange = { note = it.take(Contacts.MAX_NOTE) },
            label = { Text(stringResource(FeatureSocialR.string.shell_more_note)) },
            modifier = Modifier.fillMaxWidth(),
        )
        ThemedSectionTitle(
            title = stringResource(FeatureSocialR.string.shell_more_links),
            fillMaxWidth = true,
        )
        for (l in links) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${stringResource(l.service.labelRes())}: ${l.label}", Modifier.weight(1f))
                ThemedButton(
                    onClick = { links = links - l },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) { Text(stringResource(FeatureSocialR.string.shell_more_remove)) }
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
            value = input,
            onValueChange = {
                input = it
                error = null
            },
            label = { Text(stringResource(FeatureSocialR.string.shell_more_username_id_or_address)) },
            singleLine = true,
            isError = error != null,
            errorMessage = error,
            supportingText = {
                error?.let {
                    Text(it, modifier = Modifier.linkpointPoliteStatus())
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        ThemedButton(
            onClick = {
                when (val r = Contacts.normalizeLink(service, input)) {
                    is LinkResult.Ok -> {
                        links = links.filter { it.service != service } + r.link
                        input = ""
                    }

                    is LinkResult.Error -> error = r.formatLocalized(context)
                }
            },
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
        ) { Text(stringResource(FeatureSocialR.string.shell_more_add_link)) }
        ThemedFlowActionRow(
            horizontalSpacing = density.listSpacing,
            verticalSpacing = density.listSpacing,
        ) {
            ThemedButton(
                onClick = {
                    onSave(c.copy(note = note, links = links, updatedAt = System.currentTimeMillis()))
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) { Text(stringResource(FeatureSocialR.string.shell_bug_report_save)) }
            ThemedButton(
                onClick = onCancel,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) { Text(stringResource(FeatureSocialR.string.shell_login_cancel)) }
        }
    }
}
