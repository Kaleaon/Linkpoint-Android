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
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.RecentPerson
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.tools.Contact
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.core.tools.Contacts
import app.linkpoint.core.tools.LinkResult
import app.linkpoint.core.tools.LinkService
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.HeadStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

internal data class AddContactCandidate(
    val id: UUID,
    val name: String,
    val sourceLabel: String,
)

internal fun buildUnsavedContactCandidates(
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

internal fun matchesContactQuery(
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

internal fun matchesMuteEntryQuery(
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
internal fun ContactsScreen(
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
    val activeGroupId by host.session.activeGroupId.collectAsStateWithLifecycle()
    val activeGroupSessions by host.session.activeGroupSessions.collectAsStateWithLifecycle()
    val groupNotices by host.session.groupNotices.collectAsStateWithLifecycle()
    val groupChat by host.session.groupChat.collectAsStateWithLifecycle()
    val chatUnread by host.session.chatUnreadState.collectAsStateWithLifecycle()
    val unreadGroupNotices by host.session.unreadGroupNoticeCounts.collectAsStateWithLifecycle()
    val muteList by host.session.muteList.collectAsStateWithLifecycle()
    val mutedIds by host.session.mutedIds.collectAsStateWithLifecycle()
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_CONTACTS] ?: "friends"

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
            contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: inner editor and LazyColumn own scroll insets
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
                    val windowLayoutClass = LocalWindowLayoutClass.current
                    val imeVisible = rememberImeVisible()
                    val scrollHeaderWithList = windowLayoutClass.isCompactHeight ||
                        maxHeight < 360.dp ||
                        imeVisible
                    val headerContent: @Composable () -> Unit = {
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
                    Column(modifier = Modifier.fillMaxSize()) {
                        if (!scrollHeaderWithList) {
                            headerContent()
                        }
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            when (activeSubView) {
                                "groups" -> {
                                    val filteredGroups = remember(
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
                                    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
                                    val canSetGroup = rememberRlvaCanSetGroup(host)
                                    if (!scrollHeaderWithList && groups.isEmpty()) {
                                        LinkpointStateBlock(
                                            message = stringResource(R.string.social_contacts_groups_empty),
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    } else if (!scrollHeaderWithList && filteredGroups.isEmpty()) {
                                        LinkpointStateBlock(
                                            message = stringResource(
                                                R.string.social_contacts_groups_filter_empty,
                                                searchQuery.trim(),
                                            ),
                                            actionLabel = stringResource(R.string.social_contacts_clear_search),
                                            onAction = { searchQuery = "" },
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    } else {
                                        val itemHorizontalPadding = if (scrollHeaderWithList) density.screenPadding else 0.dp
                                        LazyColumn(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .testTag("contacts_groups_list"),
                                            contentPadding = PaddingValues(
                                                start = if (scrollHeaderWithList) 0.dp else density.screenPadding,
                                                top = if (scrollHeaderWithList) 0.dp else density.listSpacing,
                                                end = if (scrollHeaderWithList) 0.dp else density.screenPadding,
                                                bottom = LocalShellOverlayInsets.current.calculateBottomPadding() + density.sectionSpacing,
                                            ),
                                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
                                        ) {
                                            if (scrollHeaderWithList) {
                                                item(key = "contacts_groups_header") {
                                                    Column(modifier = Modifier.fillMaxWidth()) {
                                                        headerContent()
                                                    }
                                                }
                                            }
                                            when {
                                                groups.isEmpty() -> {
                                                    item(key = "contacts_groups_empty") {
                                                        LinkpointStateBlock(
                                                            message = stringResource(R.string.social_contacts_groups_empty),
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .padding(horizontal = itemHorizontalPadding),
                                                        )
                                                    }
                                                }

                                                filteredGroups.isEmpty() -> {
                                                    item(key = "contacts_groups_filter_empty") {
                                                        LinkpointStateBlock(
                                                            message = stringResource(
                                                                R.string.social_contacts_groups_filter_empty,
                                                                searchQuery.trim(),
                                                            ),
                                                            actionLabel = stringResource(R.string.social_contacts_clear_search),
                                                            onAction = { searchQuery = "" },
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .padding(horizontal = itemHorizontalPadding),
                                                        )
                                                    }
                                                }

                                                else -> {
                                                    items(filteredGroups, key = { "contacts_group_${it.id}" }) { g ->
                                                        val isTagActive = g.id == activeGroupId
                                                        val isChatActive = g.id in activeGroupSessions
                                                        val groupNoticeCount = groupNotices.count { it.groupId == g.id }
                                                        Box(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .padding(horizontal = itemHorizontalPadding),
                                                        ) {
                                                            GroupListCard(
                                                                group = g,
                                                                isTagActive = isTagActive,
                                                                isChatActive = isChatActive,
                                                                groupNoticeCount = groupNoticeCount,
                                                                memberCount = groupProfiles[g.id]?.memberCount,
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
                                    }
                                }

                                "blocked" -> {
                                    val filteredMutes = remember(muteList, knownNames, searchQuery, activeLocaleTags, activeLocale) {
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
                                    val onCopyUuid: (UUID) -> Unit = { uuid ->
                                        val uuidText = uuid.toString()
                                        val copiedLabel = ctx.getString(R.string.commerce_upload_notice_copied_uuid).format(uuidText)
                                        val _ = scope.launch {
                                            clipboard.setClipEntry(
                                                ClipData.newPlainText("uuid", uuidText).toClipEntry(),
                                            )
                                            val _ = snack.showSnackbar(copiedLabel)
                                        }
                                    }
                                    if (!scrollHeaderWithList && muteList.isEmpty()) {
                                        LinkpointStateBlock(
                                            message = stringResource(R.string.social_contacts_blocked_empty),
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    } else if (!scrollHeaderWithList && filteredMutes.isEmpty()) {
                                        LinkpointStateBlock(
                                            message = stringResource(
                                                R.string.social_contacts_blocked_filter_empty,
                                                searchQuery.trim(),
                                            ),
                                            actionLabel = stringResource(R.string.social_contacts_clear_search),
                                            onAction = { searchQuery = "" },
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    } else {
                                        val itemHorizontalPadding = if (scrollHeaderWithList) density.screenPadding else 0.dp
                                        LazyColumn(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .testTag("contacts_blocked_list"),
                                            contentPadding = PaddingValues(
                                                start = if (scrollHeaderWithList) 0.dp else density.screenPadding,
                                                top = if (scrollHeaderWithList) 0.dp else density.listSpacing,
                                                end = if (scrollHeaderWithList) 0.dp else density.screenPadding,
                                                bottom = LocalShellOverlayInsets.current.calculateBottomPadding() + density.sectionSpacing,
                                            ),
                                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
                                        ) {
                                            if (scrollHeaderWithList) {
                                                item(key = "contacts_blocked_header") {
                                                    Column(modifier = Modifier.fillMaxWidth()) {
                                                        headerContent()
                                                    }
                                                }
                                            }
                                            when {
                                                muteList.isEmpty() -> {
                                                    item(key = "contacts_blocked_empty") {
                                                        LinkpointStateBlock(
                                                            message = stringResource(R.string.social_contacts_blocked_empty),
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .padding(horizontal = itemHorizontalPadding),
                                                        )
                                                    }
                                                }

                                                filteredMutes.isEmpty() -> {
                                                    item(key = "contacts_blocked_filter_empty") {
                                                        LinkpointStateBlock(
                                                            message = stringResource(
                                                                R.string.social_contacts_blocked_filter_empty,
                                                                searchQuery.trim(),
                                                            ),
                                                            actionLabel = stringResource(R.string.social_contacts_clear_search),
                                                            onAction = { searchQuery = "" },
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .padding(horizontal = itemHorizontalPadding),
                                                        )
                                                    }
                                                }

                                                else -> {
                                                    items(
                                                        filteredMutes,
                                                        key = { entry -> "contacts_mute_${entry.type.code}_${entry.id}_${entry.name}" },
                                                    ) { entry ->
                                                        val displayName = entry.name.ifBlank { knownNames[entry.id] ?: "—" }
                                                        Box(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .padding(horizontal = itemHorizontalPadding),
                                                        ) {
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
                                    }
                                }

                                else -> {
                                    val sortedContacts = remember(contacts, activeLocaleTags, activeLocale) {
                                        contacts.sortedWith(
                                            compareBy<Contact, String>(
                                                LocaleFormatters.stringComparator(locale = activeLocale),
                                            ) { it.name }.thenBy { it.id },
                                        )
                                    }
                                    val filteredContacts = remember(sortedContacts, contactSetState, mutedIds, searchQuery) {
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
                                    if (!scrollHeaderWithList && contacts.isEmpty()) {
                                        LinkpointStateBlock(
                                            message = stringResource(R.string.social_contacts_empty_hint),
                                            actionLabel = stringResource(R.string.social_contacts_add_contact),
                                            onAction = { showAddDialog = true },
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .verticalScroll(rememberScrollState()),
                                        )
                                    } else if (!scrollHeaderWithList && filteredContacts.isEmpty()) {
                                        LinkpointStateBlock(
                                            message = stringResource(
                                                R.string.social_contacts_filter_empty,
                                                searchQuery.trim(),
                                            ),
                                            actionLabel = stringResource(R.string.social_contacts_clear_search),
                                            onAction = { searchQuery = "" },
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .verticalScroll(rememberScrollState()),
                                        )
                                    } else {
                                        LazyColumn(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .testTag("contacts_friends_list"),
                                            contentPadding = PaddingValues(
                                                bottom = LocalShellOverlayInsets.current.calculateBottomPadding(),
                                            ),
                                        ) {
                                            if (scrollHeaderWithList) {
                                                item(key = "contacts_friends_header") {
                                                    Column(modifier = Modifier.fillMaxWidth()) {
                                                        headerContent()
                                                    }
                                                }
                                            }
                                            when {
                                                contacts.isEmpty() -> {
                                                    item(key = "contacts_friends_empty") {
                                                        LinkpointStateBlock(
                                                            message = stringResource(R.string.social_contacts_empty_hint),
                                                            actionLabel = stringResource(R.string.social_contacts_add_contact),
                                                            onAction = { showAddDialog = true },
                                                            modifier = Modifier.fillMaxWidth(),
                                                        )
                                                    }
                                                }

                                                filteredContacts.isEmpty() -> {
                                                    item(key = "contacts_friends_filter_empty") {
                                                        LinkpointStateBlock(
                                                            message = stringResource(
                                                                R.string.social_contacts_filter_empty,
                                                                searchQuery.trim(),
                                                            ),
                                                            actionLabel = stringResource(R.string.social_contacts_clear_search),
                                                            onAction = { searchQuery = "" },
                                                            modifier = Modifier.fillMaxWidth(),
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
                                                                            stringResource(R.string.social_contacts_no_note_or_links)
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
                                                            trailingContent = {
                                                                ThemedFlowActionRow(
                                                                    fillMaxWidth = false,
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
                                                                                    R.string.social_contacts_send_im_cd,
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
                                                                                    R.string.social_contacts_open_profile_cd,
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
                                                                                R.string.social_contacts_edit_cd,
                                                                                c.name,
                                                                            ),
                                                                        )
                                                                    }
                                                                    ThemedIconButton(
                                                                        onClick = {
                                                                            val removed = c
                                                                            host.deleteContact(removed.id)
                                                                            val msg = ctx.getString(
                                                                                R.string.shell_more_contact_deleted_undo,
                                                                                removed.name,
                                                                            )
                                                                            val undoLabel = ctx.getString(R.string.shell_undo_action)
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
                                                                                R.string.social_contacts_delete_cd,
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
                                                                            val msg = ctx.getString(R.string.contacts_open_link_failed)
                                                                            val _ = scope.launch { val _ = snack.showSnackbar(msg) }
                                                                        } catch (_: SecurityException) {
                                                                            val msg = ctx.getString(R.string.contacts_open_link_failed)
                                                                            val _ = scope.launch { val _ = snack.showSnackbar(msg) }
                                                                        }
                                                                    },
                                                                    label = { Text(l.label) },
                                                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                                                )
                                                            }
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
        val friendLabel = stringResource(R.string.social_people_badge_friend)
        val recentLabel = stringResource(R.string.social_people_hub_tab_recent)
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
        ThemedTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            label = { Text(stringResource(R.string.social_contacts_search_label)) },
            placeholder = { Text(stringResource(R.string.social_contacts_search_placeholder)) },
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
                            contentDescription = stringResource(R.string.social_contacts_clear_search),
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
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.social_contacts_add_contact))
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
    val cs = MaterialTheme.colorScheme
    var nameInput by rememberSaveable { mutableStateOf("") }
    var uuidInput by rememberSaveable { mutableStateOf("") }
    var noteInput by rememberSaveable { mutableStateOf("") }
    var nameError by remember { mutableStateOf<String?>(null) }
    var uuidError by remember { mutableStateOf<String?>(null) }

    val emptyNameError = stringResource(R.string.social_contacts_add_error_empty_name)
    val invalidUuidError = stringResource(R.string.social_contacts_add_error_invalid_uuid)

    ThemedDialog(
        title = stringResource(R.string.social_contacts_add_dialog_title),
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
                Text(stringResource(R.string.shell_bug_report_save))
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
                Text(stringResource(R.string.shell_login_cancel))
            }
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Text(
                text = stringResource(R.string.social_contacts_add_dialog_hint),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            if (candidates.isNotEmpty()) {
                ThemedSectionTitle(
                    title = stringResource(R.string.social_contacts_add_pick_section),
                    fillMaxWidth = true,
                )
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
                    for (candidate in candidates.take(8)) {
                        val isSelected = uuidInput.trim().equals(candidate.id.toString(), ignoreCase = true)
                        ThemedSurface(
                            onClick = {
                                nameInput = candidate.name
                                uuidInput = candidate.id.toString()
                                nameError = null
                                uuidError = null
                            },
                            role = ThemedSurfaceRole.CARD,
                            containerColor = if (isSelected) cs.primaryContainer else cs.surfaceContainerLow,
                            borderColor = if (isSelected) cs.primary else cs.outlineVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics { role = Role.Button }
                                .testTagForPersonId("add_contact_candidate", candidate.id),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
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
                                        color = if (isSelected) cs.onPrimaryContainer else cs.onSurfaceVariant,
                                    )
                                }
                                if (isSelected) {
                                    Icon(
                                        imageVector = LinkpointIcons.Status.Confirm,
                                        contentDescription = null,
                                        tint = cs.onPrimaryContainer,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                ThemedSectionTitle(
                    title = stringResource(R.string.social_contacts_add_manual_section),
                    fillMaxWidth = true,
                )
            }
            ThemedTextField(
                value = nameInput,
                onValueChange = {
                    nameInput = it
                    nameError = null
                },
                label = { Text(stringResource(R.string.social_contacts_add_name_label)) },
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
                label = { Text(stringResource(R.string.social_contacts_add_uuid_label)) },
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
            ThemedTextField(
                value = noteInput,
                onValueChange = { noteInput = it.take(Contacts.MAX_NOTE) },
                label = { Text(stringResource(R.string.social_contacts_add_note_label)) },
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("add_contact_note_input"),
            )
        }
    }
}

@Composable
private fun ContactEditor(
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
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(density.screenPadding),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        val contactTitleStyle = if (LocalLinkpointLook.current.look.head == HeadStyle.EDITORIAL) {
            LayoutPacks.editorialMastheadTitleStyle(LocalLinkpointLayout.current, MaterialTheme.typography)
        } else {
            MaterialTheme.typography.titleLarge
        }
        Text(c.name, style = contactTitleStyle)
        ThemedTextField(
            value = note,
            onValueChange = { note = it.take(Contacts.MAX_NOTE) },
            label = { Text(stringResource(R.string.shell_more_note)) },
            modifier = Modifier.fillMaxWidth(),
        )
        ThemedSectionTitle(
            title = stringResource(R.string.shell_more_links),
            fillMaxWidth = true,
        )
        for (l in links) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${stringResource(l.service.labelRes())}: ${l.label}", Modifier.weight(1f))
                ThemedButton(
                    onClick = { links = links - l },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) { Text(stringResource(R.string.shell_more_remove)) }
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
            label = { Text(stringResource(R.string.shell_more_username_id_or_address)) },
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
        ) { Text(stringResource(R.string.shell_more_add_link)) }
        ThemedFlowActionRow(
            horizontalSpacing = density.listSpacing,
            verticalSpacing = density.listSpacing,
        ) {
            ThemedButton(
                onClick = {
                    onSave(c.copy(note = note, links = links, updatedAt = System.currentTimeMillis()))
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) { Text(stringResource(R.string.shell_bug_report_save)) }
            ThemedButton(
                onClick = onCancel,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) { Text(stringResource(R.string.shell_login_cancel)) }
        }
    }
}
