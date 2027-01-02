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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.RecentPerson
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.tools.Contact
import app.linkpoint.core.tools.ContactLink
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.core.tools.Contacts
import app.linkpoint.core.tools.LinkResult
import app.linkpoint.core.tools.LinkService
import app.linkpoint.core.tools.ResolvedContactSetInfo
import app.linkpoint.viewer.RlvaPrivacyPolicy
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
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ArtDecoRuleHeaderDivider
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ManualUuidDisclosure
import app.linkpoint.viewer.ui.components.MovableFoldableHeaderList
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointHeaderTitleSemantics
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.ui.components.worldTextInputFocus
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

private sealed interface ContactSheetState {
    data object Create : ContactSheetState
    data class Edit(val contact: Contact) : ContactSheetState
}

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
    hideNames: Boolean = false,
): Boolean {
    val q = query.trim()
    if (q.isEmpty()) return true
    return (!hideNames && contact.name.contains(q, ignoreCase = true)) ||
        displayName.contains(q, ignoreCase = true) ||
        contact.note.contains(q, ignoreCase = true) ||
        contact.links.any { link ->
            link.label.contains(q, ignoreCase = true) ||
                link.url?.contains(q, ignoreCase = true) == true
        } ||
        setNames.any { it.contains(q, ignoreCase = true) }
}

fun matchesFriendDirectoryQuery(
    rawName: String,
    displayName: String,
    statusLabel: String?,
    linkedContact: Contact?,
    setNames: List<String>,
    query: String,
    hideNames: Boolean = false,
): Boolean {
    val q = query.trim()
    if (q.isEmpty()) return true
    return (!hideNames && rawName.contains(q, ignoreCase = true)) ||
        displayName.contains(q, ignoreCase = true) ||
        (statusLabel != null && statusLabel.contains(q, ignoreCase = true)) ||
        (linkedContact != null && matchesContactQuery(linkedContact, displayName, setNames, q, hideNames = hideNames)) ||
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
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val privacyPolicy = remember(rlvaEnabled, rlvaRestrictions) {
        RlvaPrivacyRedactor.resolve(rlvaEnabled, host.session.rlva)
    }
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_CONTACTS] ?: "friends"
    val isFriendsSubView = activeSubView != "groups" && activeSubView != "blocked"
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
    var selectedSetId by rememberSaveable { mutableStateOf<String?>(null) }
    var showSetsManager by remember { mutableStateOf(false) }
    var editorSheetState by remember { mutableStateOf<ContactSheetState?>(null) }

    LaunchedEffect(contactSetState.sets, selectedSetId) {
        if (selectedSetId != null && contactSetState.sets.none { it.id == selectedSetId }) {
            selectedSetId = null
        }
    }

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
    val onlineLabel = stringResource(FeatureSocialR.string.presence_status_online)
    val offlineLabel = stringResource(FeatureSocialR.string.presence_status_offline)
    val contactsById = remember(contacts) { contacts.associateBy { it.id } }

    Box(Modifier.fillMaxSize()) {
        ResponsiveScreenContainer(
            modifier = Modifier.fillMaxSize(),
            contentModifier = Modifier.testTag("contacts_screen_content"),
            contentPadding = PaddingValues(),
        ) {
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

                val filteredFriends = if (isFriendsSubView) {
                    remember(
                        friends,
                        knownNames,
                        contactsById,
                        contactSetState,
                        mutedIds,
                        selectedSetId,
                        searchQuery,
                        privacyPolicy,
                        onlineLabel,
                        offlineLabel,
                        activeLocaleTags,
                        activeLocale,
                    ) {
                        val comparator = LocaleFormatters.stringComparator(locale = activeLocale)
                        friends
                            .filter { friend ->
                                val blocked = friend.id in mutedIds
                                val resolvedSet = ContactSets.resolve(contactSetState, friend.id, isBlocked = blocked)
                                val matchesSet = selectedSetId == null ||
                                    (!blocked && resolvedSet.sets.any { it.id == selectedSetId })
                                if (!matchesSet) return@filter false
                                val rawName = friend.name?.takeIf { it.isNotBlank() }
                                    ?: knownNames[friend.id]?.takeIf { it.isNotBlank() }
                                    ?: "—"
                                val hideName = privacyPolicy.hideNameFor(friend.id)
                                val displayName = if (hideName) {
                                    RlvaPrivacyRedactor.redactResidentName(rawName, privacyPolicy, avatarId = friend.id)
                                } else {
                                    resolvedSet.displayName(rawName)
                                }
                                val statusLabel = when (friend.online) {
                                    true -> onlineLabel
                                    false -> offlineLabel
                                    null -> null
                                }
                                matchesFriendDirectoryQuery(
                                    rawName = rawName,
                                    displayName = displayName,
                                    statusLabel = statusLabel,
                                    linkedContact = contactsById[friend.id.toString()],
                                    setNames = if (blocked) emptyList() else resolvedSet.sets.map { it.name },
                                    query = searchQuery,
                                    hideNames = hideName,
                                )
                            }
                            .sortedWith(
                                compareByDescending<Friend> { it.online == true }
                                    .thenBy(comparator) { friend ->
                                        val blocked = friend.id in mutedIds
                                        val resolvedSet = ContactSets.resolve(contactSetState, friend.id, isBlocked = blocked)
                                        val rawName = friend.name?.takeIf { it.isNotBlank() }
                                            ?: knownNames[friend.id]?.takeIf { it.isNotBlank() }
                                            ?: "—"
                                        if (privacyPolicy.hideNameFor(friend.id)) {
                                            RlvaPrivacyRedactor.redactResidentName(rawName, privacyPolicy, avatarId = friend.id)
                                        } else {
                                            resolvedSet.displayName(rawName)
                                        }
                                    }
                                    .thenBy { it.id.toString() },
                            )
                    }
                } else {
                    emptyList()
                }

                val sortedContacts = if (isFriendsSubView) {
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
                val filteredContacts = if (isFriendsSubView) {
                    remember(sortedContacts, contactSetState, mutedIds, selectedSetId, searchQuery, privacyPolicy) {
                        sortedContacts.filter { c ->
                            val contactUuid = contactIdentityUuid(c.id)
                            val blocked = contactUuid != null && contactUuid in mutedIds
                            val resolvedSet = ContactSets.resolve(contactSetState, contactUuid, isBlocked = blocked)
                            val matchesSet = selectedSetId == null ||
                                (!blocked && resolvedSet.sets.any { it.id == selectedSetId })
                            if (!matchesSet) return@filter false
                            val hideName = privacyPolicy.hideNameFor(contactUuid)
                            val displayName = if (hideName) {
                                RlvaPrivacyRedactor.redactResidentName(c.name, privacyPolicy, avatarId = contactUuid)
                            } else {
                                resolvedSet.displayName(c.name)
                            }
                            matchesContactQuery(
                                contact = c,
                                displayName = displayName,
                                setNames = if (blocked) emptyList() else resolvedSet.sets.map { it.name },
                                query = searchQuery,
                                hideNames = hideName,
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
                                onAddContactClick = { editorSheetState = ContactSheetState.Create },
                                showContactSetFilterBar = isFriendsSubView,
                                contactSets = contactSetState.sets,
                                selectedSetId = selectedSetId,
                                friends = friends,
                                onSelectSet = { selectedSetId = it },
                                onOpenSetsManager = { showSetsManager = true },
                            )
                            ThemedHorizontalDivider()
                        }
                    },
                ) {
                    when (activeSubView) {
                        "groups" -> contactsGroupsSection(
                            host = host,
                            groups = groups,
                            filteredGroups = filteredGroups,
                            groupProfiles = groupProfiles,
                            groupTitles = groupTitles,
                            activeGroupId = activeGroupId,
                            activeGroupSessions = activeGroupSessions,
                            groupNotices = groupNotices,
                            unreadGroupNotices = unreadGroupNotices,
                            canSetGroup = canSetGroup,
                            disconnectedMsg = disconnectedMsg,
                            searchQuery = searchQuery,
                            foldHeaderIntoList = foldHeaderIntoList,
                            onClearSearch = { searchQuery = "" },
                            onShowMessage = { msg -> val _ = scope.launch { val _ = snack.showSnackbar(msg) } },
                        )

                        "blocked" -> contactsBlockedSection(
                            host = host,
                            muteList = muteList,
                            filteredMutes = filteredMutes,
                            knownNames = knownNames,
                            searchQuery = searchQuery,
                            foldHeaderIntoList = foldHeaderIntoList,
                            onCopyUuid = onCopyUuid,
                            onClearSearch = { searchQuery = "" },
                        )

                        else -> contactsFriendsDirectorySections(
                            host = host,
                            friends = friends,
                            contacts = contacts,
                            filteredFriends = filteredFriends,
                            filteredContacts = filteredContacts,
                            knownNames = knownNames,
                            contactsById = contactsById,
                            contactSetState = contactSetState,
                            mutedIds = mutedIds,
                            privacyPolicy = privacyPolicy,
                            searchQuery = searchQuery,
                            selectedSetId = selectedSetId,
                            foldHeaderIntoList = foldHeaderIntoList,
                            onAddContact = { editorSheetState = ContactSheetState.Create },
                            onEditContact = { target -> editorSheetState = ContactSheetState.Edit(target) },
                            onClearFilters = {
                                searchQuery = ""
                                selectedSetId = null
                            },
                            onDeleteContact = { removed ->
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
                            onOpenLink = { link ->
                                // Only validated http(s) links are ever stored, so this cannot open anything else.
                                val intent = Intent(
                                    Intent.ACTION_VIEW,
                                    checkNotNull(link.url).toUri(),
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
                        )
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

    ContactsScreenOverlays(
        host = host,
        showSetsManager = showSetsManager,
        onDismissSetsManager = { showSetsManager = false },
        editorSheetState = editorSheetState,
        onDismissEditorSheet = { editorSheetState = null },
        contacts = contacts,
        contactsById = contactsById,
        contactSetState = contactSetState,
        selectedSetId = selectedSetId,
        friends = friends,
        recentPeople = recentPeople,
        knownNames = knownNames,
        privacyPolicy = privacyPolicy,
        activeSubView = activeSubView,
        activeLocale = activeLocale,
    )
}

private fun LazyListScope.contactsFriendsDirectorySections(
    host: ViewerHost,
    friends: List<Friend>,
    contacts: List<Contact>,
    filteredFriends: List<Friend>,
    filteredContacts: List<Contact>,
    knownNames: Map<UUID, String>,
    contactsById: Map<String, Contact>,
    contactSetState: ContactSetState,
    mutedIds: Set<UUID>,
    privacyPolicy: RlvaPrivacyPolicy,
    searchQuery: String,
    selectedSetId: String?,
    foldHeaderIntoList: Boolean,
    onAddContact: () -> Unit,
    onEditContact: (Contact) -> Unit,
    onClearFilters: () -> Unit,
    onDeleteContact: (Contact) -> Unit,
    onOpenLink: (ContactLink) -> Unit,
) {
    when {
        friends.isEmpty() && contacts.isEmpty() -> {
            item(key = "contacts_friends_empty") {
                LinkpointStateBlock(
                    message = stringResource(FeatureSocialR.string.social_contacts_empty_hint),
                    actionLabel = stringResource(FeatureSocialR.string.social_contacts_add_contact),
                    onAction = onAddContact,
                    modifier = if (foldHeaderIntoList) {
                        Modifier.fillMaxWidth()
                    } else {
                        Modifier.fillParentMaxSize()
                    },
                )
            }
        }

        filteredFriends.isEmpty() && filteredContacts.isEmpty() -> {
            item(key = "contacts_friends_filter_empty") {
                val hasSetFilter = selectedSetId != null
                LinkpointStateBlock(
                    message = if (hasSetFilter) {
                        stringResource(FeatureSocialR.string.social_contacts_filter_set_empty)
                    } else {
                        stringResource(
                            FeatureSocialR.string.social_contacts_filter_empty,
                            searchQuery.trim(),
                        )
                    },
                    actionLabel = if (hasSetFilter) {
                        stringResource(UiComponentsR.string.radar_clear_filters)
                    } else {
                        stringResource(FeatureSocialR.string.social_contacts_clear_search)
                    },
                    onAction = onClearFilters,
                    modifier = if (foldHeaderIntoList) {
                        Modifier.fillMaxWidth()
                    } else {
                        Modifier.fillParentMaxSize()
                    },
                )
            }
        }

        else -> {
            if (filteredFriends.isNotEmpty()) {
                item(key = "contacts_section_grid_friends") {
                    val density = LocalLinkpointLook.current.densityTokens
                    ThemedSectionTitle(
                        title = stringResource(
                            FeatureSocialR.string.social_contacts_section_grid_friends,
                            filteredFriends.size,
                        ),
                        fillMaxWidth = true,
                        modifier = Modifier
                            .padding(
                                start = density.screenPadding,
                                end = density.screenPadding,
                                top = density.listSpacing,
                                bottom = density.compactSpacing,
                            )
                            .testTag("contacts_section_grid_friends"),
                    )
                }
                items(filteredFriends, key = { "grid_friend_${it.id}" }) { friend ->
                    val rawName = friend.name?.takeIf { it.isNotBlank() }
                        ?: knownNames[friend.id]?.takeIf { it.isNotBlank() }
                        ?: "—"
                    val blocked = friend.id in mutedIds
                    val resolvedSet = ContactSets.resolve(contactSetState, friend.id, isBlocked = blocked)
                    val linkedContact = contactsById[friend.id.toString()]
                    GridFriendContactRow(
                        friend = friend,
                        rawName = rawName,
                        blocked = blocked,
                        resolvedSet = resolvedSet,
                        linkedContact = linkedContact,
                        privacyPolicy = privacyPolicy,
                        onSendIm = { host.imTarget.value = friend.id to rawName },
                        onOpenProfile = { host.openProfile(friend.id, rawName) },
                        onEditNote = {
                            val now = System.currentTimeMillis()
                            val target = linkedContact ?: Contact(
                                id = friend.id.toString(),
                                name = rawName,
                                note = "",
                                links = emptyList(),
                                savedAt = now,
                                updatedAt = now,
                            )
                            onEditContact(target)
                        },
                    )
                }
            }

            if (filteredContacts.isNotEmpty()) {
                item(key = "contacts_section_on_device") {
                    val density = LocalLinkpointLook.current.densityTokens
                    ThemedSectionTitle(
                        title = stringResource(
                            FeatureSocialR.string.social_contacts_section_on_device,
                            filteredContacts.size,
                        ),
                        fillMaxWidth = true,
                        modifier = Modifier
                            .padding(
                                start = density.screenPadding,
                                end = density.screenPadding,
                                top = density.listSpacing,
                                bottom = density.compactSpacing,
                            )
                            .testTag("contacts_section_on_device"),
                    )
                }
                items(filteredContacts, key = { it.id }) { c ->
                    val contactUuid = remember(c.id) { contactIdentityUuid(c.id) }
                    val blocked = contactUuid != null && contactUuid in mutedIds
                    val resolvedSet = ContactSets.resolve(contactSetState, contactUuid, isBlocked = blocked)
                    SavedContactRow(
                        contact = c,
                        contactUuid = contactUuid,
                        blocked = blocked,
                        resolvedSet = resolvedSet,
                        privacyPolicy = privacyPolicy,
                        onSendIm = { uuid -> host.imTarget.value = uuid to c.name },
                        onOpenProfile = { uuid -> host.openProfile(uuid, c.name) },
                        onEdit = { onEditContact(c) },
                        onDelete = { onDeleteContact(c) },
                        onOpenLink = onOpenLink,
                    )
                }
            }
        }
    }
}

@Composable
private fun ContactsScreenOverlays(
    host: ViewerHost,
    showSetsManager: Boolean,
    onDismissSetsManager: () -> Unit,
    editorSheetState: ContactSheetState?,
    onDismissEditorSheet: () -> Unit,
    contacts: List<Contact>,
    contactsById: Map<String, Contact>,
    contactSetState: ContactSetState,
    selectedSetId: String?,
    friends: List<Friend>,
    recentPeople: List<RecentPerson>,
    knownNames: Map<UUID, String>,
    privacyPolicy: RlvaPrivacyPolicy,
    activeSubView: String,
    activeLocale: Locale,
) {
    if (showSetsManager) {
        ContactSetsManagerSheet(
            sets = contactSetState.sets,
            friends = friends,
            onCreateSet = { name, colorArgb, notifyPresence, sortByOnline ->
                host.createContactSet(
                    name = name,
                    colorArgb = colorArgb,
                    notifyPresence = notifyPresence,
                    sortByOnline = sortByOnline,
                )
            },
            onUpdateSet = { setId, name, colorArgb, notifyPresence, sortByOnline ->
                host.updateContactSet(
                    setId = setId,
                    name = name,
                    colorArgb = colorArgb,
                    notifyPresence = notifyPresence,
                    sortByOnline = sortByOnline,
                )
            },
            onDeleteSet = { setId -> host.deleteContactSet(setId) },
            onSetMembers = { setId, memberIds -> host.setContactSetMembers(setId, memberIds) },
            onDismiss = onDismissSetsManager,
        )
    }

    if (editorSheetState != null) {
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
        ContactEditorSheet(
            host = host,
            sheetState = editorSheetState,
            contactSetState = contactSetState,
            initialSelectedSetId = selectedSetId,
            candidates = candidates,
            existingContactsById = contactsById,
            privacyPolicy = privacyPolicy,
            onDismiss = onDismissEditorSheet,
            onSave = { contact, updatedSetIds ->
                host.saveContact(contact)
                val targetUuid = contactIdentityUuid(contact.id)
                if (targetUuid != null && updatedSetIds != null) {
                    val currentSets = ContactSets.setsFor(contactSetState, targetUuid).map { it.id }.toSet()
                    for (set in contactSetState.sets) {
                        val shouldBeMember = set.id in updatedSetIds
                        val isMember = set.id in currentSets
                        if (shouldBeMember != isMember) {
                            host.setContactSetMembership(set.id, targetUuid, shouldBeMember)
                        }
                    }
                }
                onDismissEditorSheet()
                if (editorSheetState is ContactSheetState.Create && activeSubView != "friends") {
                    host.subViews.select(ScreenSubViewRegistry.SCREEN_CONTACTS, "friends")
                }
            },
        )
    }
}

@Composable
private fun GridFriendContactRow(
    friend: Friend,
    rawName: String,
    blocked: Boolean,
    resolvedSet: ResolvedContactSetInfo,
    linkedContact: Contact?,
    privacyPolicy: RlvaPrivacyPolicy,
    onSendIm: () -> Unit,
    onOpenProfile: () -> Unit,
    onEditNote: () -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val hideName = privacyPolicy.hideNameFor(friend.id)
    val displayName = if (hideName) {
        RlvaPrivacyRedactor.redactResidentName(rawName, privacyPolicy, avatarId = friend.id)
    } else {
        resolvedSet.displayName(rawName)
    }
    val statusText = when (friend.online) {
        true -> stringResource(FeatureSocialR.string.presence_status_online)
        false -> stringResource(FeatureSocialR.string.presence_status_offline)
        null -> null
    }
    SafeListItem(
        modifier = Modifier.testTagForPersonId("contacts_grid_friend_row", friend.id),
        headlineContent = {
            Text(displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2)) {
                val summary = listOfNotNull(
                    statusText,
                    if (!hideName && resolvedSet.hasAlias) rawName else null,
                    linkedContact?.note?.takeIf { it.isNotBlank() },
                    linkedContact?.links?.joinToString(", ") { it.label }?.takeIf { it.isNotBlank() },
                ).joinToString(" · ")
                if (summary.isNotBlank()) {
                    Text(
                        text = summary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!blocked && resolvedSet.sets.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
                    ) {
                        for (set in resolvedSet.sets.take(3)) {
                            ContactSetBadge(
                                set = set,
                                modifier = Modifier.testTagForContactId("grid_friend_set_badge", friend.id.toString(), set.id),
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
                ThemedIconButton(
                    onClick = onSendIm,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTagForPersonId("grid_friend_im", friend.id),
                ) {
                    Icon(
                        LinkpointIcons.Comms.Chat,
                        contentDescription = stringResource(FeatureSocialR.string.social_contacts_send_im_cd, displayName),
                    )
                }
                ThemedIconButton(
                    onClick = onOpenProfile,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTagForPersonId("grid_friend_profile", friend.id),
                ) {
                    Icon(
                        LinkpointIcons.Avatar.Profile,
                        contentDescription = stringResource(FeatureSocialR.string.social_contacts_open_profile_cd, displayName),
                    )
                }
                ThemedIconButton(
                    onClick = onEditNote,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTagForPersonId("grid_friend_edit_note", friend.id),
                ) {
                    Icon(
                        LinkpointIcons.Action.Edit,
                        contentDescription = stringResource(FeatureSocialR.string.social_contacts_save_note_cd, displayName),
                    )
                }
            }
        },
        role = Role.Button,
        onClick = onEditNote,
    )
    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
}

@Composable
private fun SavedContactRow(
    contact: Contact,
    contactUuid: UUID?,
    blocked: Boolean,
    resolvedSet: ResolvedContactSetInfo,
    privacyPolicy: RlvaPrivacyPolicy,
    onSendIm: (UUID) -> Unit,
    onOpenProfile: (UUID) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onOpenLink: (ContactLink) -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val hideName = privacyPolicy.hideNameFor(contactUuid)
    val displayName = if (hideName) {
        RlvaPrivacyRedactor.redactResidentName(contact.name, privacyPolicy, avatarId = contactUuid)
    } else {
        resolvedSet.displayName(contact.name)
    }
    SafeListItem(
        headlineContent = {
            Text(displayName, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing / 2)) {
                Text(
                    text = listOf(
                        if (!hideName && resolvedSet.hasAlias) contact.name else null,
                        contact.note.takeIf { it.isNotBlank() },
                        contact.links.joinToString(", ") { it.label }.takeIf { it.isNotBlank() },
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
                                modifier = Modifier.testTagForContactId("contact_set_badge", contact.id, set.id),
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
                        onClick = { onSendIm(contactUuid) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTagForContactId("contact_im", contact.id),
                    ) {
                        Icon(
                            LinkpointIcons.Comms.Chat,
                            contentDescription = stringResource(
                                FeatureSocialR.string.social_contacts_send_im_cd,
                                displayName,
                            ),
                        )
                    }
                    ThemedIconButton(
                        onClick = { onOpenProfile(contactUuid) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTagForContactId("contact_open_profile", contact.id),
                    ) {
                        Icon(
                            LinkpointIcons.Avatar.Profile,
                            contentDescription = stringResource(
                                FeatureSocialR.string.social_contacts_open_profile_cd,
                                displayName,
                            ),
                        )
                    }
                }
                ThemedIconButton(
                    onClick = onEdit,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTagForContactId("contact_edit", contact.id),
                ) {
                    Icon(
                        LinkpointIcons.Action.Edit,
                        contentDescription = stringResource(
                            FeatureSocialR.string.social_contacts_edit_cd,
                            displayName,
                        ),
                    )
                }
                ThemedIconButton(
                    onClick = onDelete,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTagForContactId("contact_delete", contact.id),
                ) {
                    Icon(
                        LinkpointIcons.Action.Trash,
                        contentDescription = stringResource(
                            FeatureSocialR.string.social_contacts_delete_cd,
                            displayName,
                        ),
                    )
                }
            }
        },
        role = Role.Button,
        onClick = onEdit,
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
        for (l in contact.links.filter { it.url != null }) {
            ThemedChip(
                onClick = { onOpenLink(l) },
                label = { Text(l.label) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            )
        }
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    }
}

@Composable
private fun ContactsDirectoryHeader(
    host: ViewerHost,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onAddContactClick: () -> Unit,
    showContactSetFilterBar: Boolean,
    contactSets: List<ContactSet>,
    selectedSetId: String?,
    friends: List<Friend>,
    onSelectSet: (String?) -> Unit,
    onOpenSetsManager: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = LocalLinkpointDensity.current.rowVerticalPadding),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing),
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
        if (showContactSetFilterBar) {
            ContactSetFilterBar(
                sets = contactSets,
                selectedSetId = selectedSetId,
                friends = friends,
                onSelectSet = onSelectSet,
                onOpenManager = onOpenSetsManager,
            )
        } else {
            Spacer(modifier = Modifier.size(LocalLinkpointDensity.current.rowVerticalPadding))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContactEditorSheet(
    host: ViewerHost,
    sheetState: ContactSheetState,
    contactSetState: ContactSetState,
    initialSelectedSetId: String?,
    candidates: List<AddContactCandidate>,
    existingContactsById: Map<String, Contact>,
    privacyPolicy: RlvaPrivacyPolicy,
    onDismiss: () -> Unit,
    onSave: (contact: Contact, selectedSetIds: Set<String>?) -> Unit,
) {
    val isCreateMode = sheetState is ContactSheetState.Create
    val initialContact = (sheetState as? ContactSheetState.Edit)?.contact
    val initialUuid = remember(initialContact) {
        initialContact?.let { contactIdentityUuid(it.id) }
    }
    val initialSetIds = remember(sheetState, contactSetState, initialSelectedSetId) {
        if (initialUuid != null) {
            ContactSets.setsFor(contactSetState, initialUuid).map { it.id }.toSet()
        } else if (isCreateMode && initialSelectedSetId != null) {
            setOf(initialSelectedSetId)
        } else {
            emptySet()
        }
    }

    var searchQuery by remember(sheetState) { mutableStateOf("") }
    var nameInput by remember(sheetState) { mutableStateOf(initialContact?.name.orEmpty()) }
    var uuidInput by remember(sheetState) { mutableStateOf(initialContact?.id.orEmpty()) }
    var noteInput by remember(sheetState) { mutableStateOf(initialContact?.note.orEmpty()) }
    var links by remember(sheetState) { mutableStateOf(initialContact?.links.orEmpty()) }
    var selectedSetIds by remember(sheetState) { mutableStateOf(initialSetIds) }
    var showManualUuid by remember(sheetState) { mutableStateOf(false) }
    var nameError by remember(sheetState) { mutableStateOf<String?>(null) }
    var uuidError by remember(sheetState) { mutableStateOf<String?>(null) }

    val emptyNameError = stringResource(FeatureSocialR.string.social_contacts_add_error_empty_name)
    val invalidUuidError = stringResource(FeatureSocialR.string.social_contacts_add_error_invalid_uuid)
    val modalSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val density = LocalLinkpointLook.current.densityTokens

    val sheetTitle = when (sheetState) {
        ContactSheetState.Create -> stringResource(FeatureSocialR.string.social_contacts_add_dialog_title)

        is ContactSheetState.Edit -> {
            val editUuid = contactIdentityUuid(sheetState.contact.id)
            val resolvedName = if (privacyPolicy.hideNameFor(editUuid)) {
                RlvaPrivacyRedactor.redactResidentName(sheetState.contact.name, privacyPolicy, avatarId = editUuid)
            } else {
                ContactSets.resolve(contactSetState, editUuid).displayName(sheetState.contact.name)
            }
            stringResource(FeatureSocialR.string.social_contacts_edit_sheet_title, resolvedName)
        }
    }

    val resolvedTargetUuid = remember(sheetState, uuidInput) {
        when (sheetState) {
            ContactSheetState.Create -> parseFallbackUuid(uuidInput)
            is ContactSheetState.Edit -> contactIdentityUuid(sheetState.contact.id)
        }
    }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = sheetTitle,
        sheetState = modalSheetState,
        onClose = onDismiss,
        scrollableBody = true,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        modifier = Modifier.testTag("contact_editor_sheet"),
        footer = {
            ThemedFlowActionRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = density.screenPadding, vertical = density.listSpacing),
                horizontalSpacing = density.listSpacing,
                verticalSpacing = density.listSpacing,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing, Alignment.End),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedButton(
                    onClick = onDismiss,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag(if (isCreateMode) "add_contact_cancel_button" else "contact_editor_cancel_button"),
                ) {
                    Text(stringResource(FeatureSocialR.string.shell_login_cancel))
                }
                ThemedButton(
                    onClick = {
                        when (sheetState) {
                            ContactSheetState.Create -> {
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
                                        links = links.ifEmpty { existing?.links.orEmpty() },
                                        savedAt = existing?.savedAt ?: now,
                                        updatedAt = now,
                                    ),
                                    selectedSetIds,
                                )
                            }

                            is ContactSheetState.Edit -> {
                                onSave(
                                    sheetState.contact.copy(
                                        note = noteInput.trim().take(Contacts.MAX_NOTE),
                                        links = links,
                                        updatedAt = System.currentTimeMillis(),
                                    ),
                                    if (resolvedTargetUuid != null) selectedSetIds else null,
                                )
                            }
                        }
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag(if (isCreateMode) "add_contact_save_button" else "contact_editor_save_button"),
                ) {
                    Text(stringResource(FeatureSocialR.string.shell_bug_report_save))
                }
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.screenPadding, vertical = density.listSpacing),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            if (isCreateMode) {
                ContactEditorCreatePicker(
                    host = host,
                    candidates = candidates,
                    privacyPolicy = privacyPolicy,
                    searchQuery = searchQuery,
                    onSearchQueryChange = { searchQuery = it },
                    selectedUuidInput = uuidInput,
                    onSelectCandidate = { candidate ->
                        nameInput = candidate.name
                        uuidInput = candidate.id.toString()
                        nameError = null
                        uuidError = null
                        val existing = existingContactsById[candidate.id.toString()]
                        if (existing != null) {
                            if (noteInput.isBlank()) noteInput = existing.note
                            if (links.isEmpty()) links = existing.links
                        }
                        val memberSets = ContactSets.setsFor(contactSetState, candidate.id).map { it.id }.toSet()
                        if (memberSets.isNotEmpty()) {
                            selectedSetIds = memberSets
                        }
                    },
                )
            }

            ThemedTextField(
                value = noteInput,
                onValueChange = { noteInput = it.take(Contacts.MAX_NOTE) },
                label = {
                    Text(
                        stringResource(
                            if (isCreateMode) FeatureSocialR.string.social_contacts_add_note_label else FeatureSocialR.string.shell_more_note,
                        ),
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag(if (isCreateMode) "add_contact_note_input" else "contact_editor_note_input"),
            )

            ContactEditorSetsAndLinksSection(
                host = host,
                sets = contactSetState.sets,
                showSetsSelector = resolvedTargetUuid != null && contactSetState.sets.isNotEmpty(),
                selectedSetIds = selectedSetIds,
                onToggleSet = { setId ->
                    selectedSetIds = if (setId in selectedSetIds) {
                        selectedSetIds - setId
                    } else {
                        selectedSetIds + setId
                    }
                },
                links = links,
                onLinksChange = { links = it },
            )

            if (isCreateMode) {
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
