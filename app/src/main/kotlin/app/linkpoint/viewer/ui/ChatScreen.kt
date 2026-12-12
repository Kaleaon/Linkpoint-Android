package app.linkpoint.viewer.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.NoticeAttachmentState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.notifications.ActiveChatView
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.draw.clip
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.ChatAnnouncementCoalescer
import app.linkpoint.viewer.ui.components.LinkifiedMessageText
import app.linkpoint.viewer.ui.components.LinkpointBadge
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.UUID
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedTextField

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(host: ViewerHost) {
    val chat by host.session.chat.collectAsState()
    val mutedIds by host.session.mutedIds.collectAsState()
    val unreadLocal by host.session.unreadLocalChat.collectAsState()
    val unreadIms by host.session.unreadImCounts.collectAsState()
    val unreadGroups by host.session.unreadGroupCounts.collectAsState()
    val unreadNotices by host.session.unreadNoticeCount.collectAsState()
    val unreadImTotal = remember(unreadIms) { unreadIms.values.sum() }
    val unreadGroupTotal = remember(unreadGroups, unreadNotices) { unreadGroups.values.sum() + unreadNotices }
    val target by host.imTarget.collectAsState()
    val groupTarget by host.groupTarget.collectAsState()
    val chatTabTarget by host.chatTabTarget.collectAsState()
    var mode by rememberSaveable { mutableIntStateOf(0) }
    val coalescer = remember { ChatAnnouncementCoalescer() }
    var liveAnnouncement by remember { mutableStateOf("") }
    var pendingVersion by remember { mutableIntStateOf(0) }

    DisposableEffect(host) {
        host.setChatScreenVisible(true)
        onDispose { host.setChatScreenVisible(false) }
    }

    LaunchedEffect(target) { if (target != null) mode = 1 }
    LaunchedEffect(groupTarget) { if (groupTarget != null) mode = 2 }
    LaunchedEffect(chatTabTarget) {
        chatTabTarget?.let { (_, requestedMode) ->
            mode = requestedMode.coerceIn(0, 2)
            host.chatTabTarget.value = null
        }
    }
    LaunchedEffect(mode) {
        if (mode == 0) {
            host.setActiveChatView(ActiveChatView.LocalChat)
        }
    }
    DisposableEffect(host) {
        onDispose { host.setActiveChatView(ActiveChatView.None) }
    }
    LaunchedEffect(mode, unreadLocal) {
        if (mode == 0 && unreadLocal > 0) {
            host.session.markLocalChatRead()
        }
    }

    LaunchedEffect(chat, mutedIds) {
        if (coalescer.ingest(chat, mutedIds)) {
            val now = System.currentTimeMillis()
            val immediate = coalescer.flush(now)
            if (immediate != null) {
                liveAnnouncement = immediate
            } else {
                pendingVersion++
            }
        }
    }

    LaunchedEffect(pendingVersion) {
        if (coalescer.hasPending) {
            val waitMs = coalescer.remainingDelayMs(System.currentTimeMillis())
            if (waitMs > 0L) delay(waitMs)
            coalescer.flush(System.currentTimeMillis(), force = true)?.let {
                liveAnnouncement = it
            }
        }
    }

    var showPresenceDialog by rememberSaveable { mutableStateOf(false) }
    var showLogsSheet by rememberSaveable { mutableStateOf(false) }
    val incomingVoiceCall by host.session.incomingVoiceCall.collectAsState()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingCallAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (!granted) {
            host.session.voice.setMicrophoneMuted(true)
        }
        val action = pendingCallAction
        pendingCallAction = null
        action?.invoke()
    }

    Box(Modifier.fillMaxSize()) {
        if (liveAnnouncement.isNotBlank()) {
            Box(
                modifier = Modifier
                    .size(1.dp)
                    .linkpointPoliteStatus(liveAnnouncement),
            )
        }
        Column(Modifier.fillMaxSize()) {
            val pendingCall = incomingVoiceCall
            if (pendingCall != null) {
                IncomingVoiceCallBanner(
                    call = pendingCall,
                    onAccept = {
                        val acceptAction = {
                            scope.launch {
                                try {
                                    host.session.acceptVoiceCall(pendingCall)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                }
                            }
                            Unit
                        }
                        val hasMic = ContextCompat.checkSelfPermission(
                            ctx,
                            Manifest.permission.RECORD_AUDIO,
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasMic) {
                            acceptAction()
                        } else {
                            pendingCallAction = acceptAction
                            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    onDecline = {
                        scope.launch {
                            try {
                                host.session.declineVoiceCall(pendingCall)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                            }
                        }
                    },
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PresenceStatusChip(
                        host = host,
                        onClick = { showPresenceDialog = true },
                    )
                    Spacer(Modifier.weight(1f))
                    ThemedHudChip(
                        label = "Logs",
                        icon = Icons.Filled.History,
                        checked = showLogsSheet,
                        onClick = { showLogsSheet = true },
                        modifier = Modifier.testTag("chat_open_logs_chip"),
                    )
                }
            }
            SecondaryTabRow(selectedTabIndex = mode) {
                Tab(
                    selected = mode == 0,
                    onClick = {
                        mode = 0
                        host.session.markLocalChatRead()
                    },
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(stringResource(R.string.social_chat_local), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            LinkpointBadge(count = unreadLocal, tag = "chat_tab_local_badge")
                        }
                    },
                    modifier = Modifier.testTag("chat_tab_local"),
                )
                Tab(
                    selected = mode == 1,
                    onClick = { mode = 1 },
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(stringResource(R.string.social_chat_messages), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            LinkpointBadge(count = unreadImTotal, tag = "chat_tab_messages_badge")
                        }
                    },
                    modifier = Modifier.testTag("chat_tab_messages"),
                )
                Tab(
                    selected = mode == 2,
                    onClick = { mode = 2 },
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(stringResource(R.string.social_chat_groups), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            LinkpointBadge(count = unreadGroupTotal, tag = "chat_tab_groups_badge")
                        }
                    },
                    modifier = Modifier.testTag("chat_tab_groups"),
                )
            }
            when (mode) {
                0 -> LocalChat(host, chat.filter { it.kind == ChatKind.LOCAL || it.kind == ChatKind.OBJECT_IM || it.kind == ChatKind.SYSTEM })
                1 -> Messages(host, chat.filter { it.kind == ChatKind.IM }, target)
                else -> GroupsChat(host, groupTarget)
            }
        }
    }

    if (showPresenceDialog) {
        PresenceSettingsDialog(
            host = host,
            onDismiss = { showPresenceDialog = false },
        )
    }
    if (showLogsSheet) {
        ChatLogHistorySheet(
            host = host,
            onDismiss = { showLogsSheet = false },
        )
    }
}

@Composable
private fun LocalChat(host: ViewerHost, lines: List<ChatEntry>) {
    val mutedIds by host.session.mutedIds.collectAsState()
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var shout by remember { mutableStateOf(false) }
    var slashStatusAnnouncement by remember { mutableStateOf("") }
    var slashErrorAnnouncement by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        if (slashStatusAnnouncement.isNotBlank()) {
            Box(
                modifier = Modifier
                    .size(1.dp)
                    .linkpointPoliteStatus(slashStatusAnnouncement)
                    .testTag("local_chat_slash_status"),
            )
        }
        if (slashErrorAnnouncement.isNotBlank()) {
            Box(
                modifier = Modifier
                    .size(1.dp)
                    .linkpointAssertiveAlert(slashErrorAnnouncement)
                    .testTag("local_chat_slash_error"),
            )
        }
        Transcript(
            lines = lines,
            modifier = Modifier.weight(1f),
            selfId = host.session.selfId,
            mutedIds = mutedIds,
            onToggleBlock = { id, name, isObject, currentlyMuted ->
                if (currentlyMuted) host.session.unmuteEntity(id, name)
                else host.session.muteEntity(id, name, isObject = isObject)
            },
            onOpenProfile = { id, name -> host.openProfile(id, name) },
            onLinkClick = { uri, sender -> host.handleViewerUri(uri, sourceLabel = sender) },
            resolveAgentName = { host.session.knownName(it) },
            resolveGroupName = { gid -> host.session.groups.value.firstOrNull { it.id == gid }?.name },
        )
        val cs = MaterialTheme.colorScheme
        val layout = LocalLinkpointLayout.current
        Composer(
            text = text,
            onText = { text = it },
            hint = if (shout) "Shout to region (or /tp, /home…)" else "Say nearby (or /tp, /home…)",
            onFocusChange = { host.worldInput.textInputFocused = it },
            leadingControl = {
                val pillShape = MaterialTheme.shapes.small
                val pillBg = if (shout) cs.tertiaryContainer else cs.surfaceContainerHigh
                val pillFg = if (shout) cs.onTertiaryContainer else cs.onSurfaceVariant
                val pillBorder = if (shout) cs.tertiary else cs.outlineVariant
                Surface(
                    shape = pillShape,
                    color = pillBg,
                    border = BorderStroke(layout.borderWidth, pillBorder),
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(pillShape)
                        .clickable(
                            role = Role.Switch,
                            onClickLabel = if (shout) "Switch to Say range" else "Switch to Shout range",
                            onClick = { shout = !shout },
                        )
                        .semantics {
                            contentDescription = if (shout) {
                                "Shout mode enabled. Tap to switch to Say."
                            } else {
                                "Say mode enabled. Tap to switch to Shout."
                            }
                        }
                        .testTag("chat_shout_switch"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Campaign,
                            contentDescription = null,
                            tint = pillFg,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = if (shout) "Shout" else "Say",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (shout) FontWeight.Bold else FontWeight.Medium,
                            color = pillFg,
                            maxLines = 1,
                        )
                    }
                }
            },
        ) {
            val defaultRange = if (shout) LocalChatRange.SHOUT else LocalChatRange.SAY
            when (val result = dispatchChatOrSlashCommand(host, text, defaultRange, scope)) {
                SlashCommandDispatchResult.Ignored -> Unit
                SlashCommandDispatchResult.ChatSent -> {
                    slashErrorAnnouncement = ""
                    text = ""
                }
                is SlashCommandDispatchResult.Status -> {
                    slashErrorAnnouncement = ""
                    slashStatusAnnouncement = result.message
                    text = ""
                }
                is SlashCommandDispatchResult.Error -> {
                    slashErrorAnnouncement = result.message
                    if (result.clearInput) text = ""
                }
            }
        }
    }
}

@Composable
private fun Messages(host: ViewerHost, ims: List<ChatEntry>, target: Pair<UUID, String>?) {
    val mutedIds by host.session.mutedIds.collectAsState()
    val knownNames by host.session.knownNames.collectAsState()
    val friends by host.session.friends.collectAsState()
    val unreadIms by host.session.unreadImCounts.collectAsState()
    var openId by remember { mutableStateOf<UUID?>(null) }
    var openName by remember { mutableStateOf("") }
    LaunchedEffect(target) { target?.let { openId = it.first; openName = it.second; host.imTarget.value = null } }
    val selfId = host.session.selfId
    val openSessionId = remember(selfId, openId) {
        val currentOpenId = openId
        if (selfId != null && currentOpenId != null) {
            app.linkpoint.core.net.Messages.imSessionId(selfId, currentOpenId)
        } else {
            null
        }
    }
    LaunchedEffect(openId, openSessionId) {
        val currentOpenId = openId
        host.setActiveChatView(
            if (currentOpenId != null) {
                ActiveChatView.PrivateIm(peerId = currentOpenId, sessionId = openSessionId)
            } else {
                ActiveChatView.None
            },
        )
    }

    val id = openId
    BackHandler(enabled = id != null) { openId = null }
    if (id == null) {
        val convos = ims.groupBy { it.sessionId }.values.map { it.last() }.sortedByDescending { it.timestampMs }
        if (convos.isEmpty()) { Empty("No messages yet. Open someone from People to start one."); return }
        LazyColumn(Modifier.fillMaxSize()) {
            items(convos, key = { it.sessionId!! }) { last ->
                val sessionKey = last.sessionId
                val other = last.fromId
                val threadEntries = ims.filter { it.sessionId == sessionKey }
                val name = resolveImThreadTitle(
                    threadEntries = threadEntries,
                    otherId = other,
                    knownNames = knownNames,
                    friends = friends,
                )
                val unreadCount = sessionKey?.let { unreadIms[it] } ?: 0
                val blocked = other != null && other in mutedIds
                SafeListItem(
                    headlineContent = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = if (blocked) "$name · Blocked" else name,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            LinkpointBadge(count = unreadCount)
                        }
                    },
                    supportingContent = {
                        Text(last.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    trailingContent = if (other != null && other != host.session.selfId) {
                        {
                            ThemedButton(
                                onClick = {
                                    if (blocked) host.session.unmuteEntity(other, name)
                                    else host.session.muteEntity(other, name, isObject = false)
                                },
                                variant = ThemedButtonVariant.TEXT,
                            ) { Text(if (blocked) "Unblock" else "Block") }
                        }
                    } else null,
                    modifier = Modifier.clickable(role = Role.Button) {
                        sessionKey?.let { host.session.markImSessionRead(it) }
                        openId = other
                        openName = name
                    },
                )
            }
        }
        return
    }
    val me = host.session.selfId
    val sid = me?.let { app.linkpoint.core.net.Messages.imSessionId(it, id) }
    val sessionUnread = sid?.let { unreadIms[it] } ?: 0
    LaunchedEffect(sid, sessionUnread) {
        if (sid != null && sessionUnread > 0) {
            host.session.markImSessionRead(sid)
        }
    }
    val lines = ims.filter { it.sessionId == sid }
    val typingPeers by host.session.typingPeers.collectAsState()
    val peerIsTyping = id in typingPeers
    val blocked = id in mutedIds
    var text by remember { mutableStateOf("") }
    val imCtx = LocalContext.current
    val imScope = rememberCoroutineScope()
    val imMicPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (!granted) host.session.voice.setMicrophoneMuted(true)
        if (sid != null) {
            imScope.launch {
                try {
                    host.session.startVoiceCall(
                        sessionId = sid,
                        label = openName,
                        isGroupCall = false,
                        targetAgentId = id,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton({ openId = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text(openName, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (id != me && sid != null) {
                IconButton(
                    onClick = {
                        val hasMic = ContextCompat.checkSelfPermission(
                            imCtx,
                            Manifest.permission.RECORD_AUDIO,
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasMic) {
                            imScope.launch {
                                try {
                                    host.session.startVoiceCall(
                                        sessionId = sid,
                                        label = openName,
                                        isGroupCall = false,
                                        targetAgentId = id,
                                    )
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                }
                            }
                        } else {
                            imMicPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("im_voice_call_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Call,
                        contentDescription = stringResource(R.string.social_voice_start_call_cd, openName),
                    )
                }
            }
            IconButton(
                onClick = { host.openProfile(id, openName) },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("im_open_profile_button"),
            ) {
                Icon(Icons.Filled.Person, contentDescription = stringResource(R.string.chat_open_profile_cd))
            }
            if (id != me) {
                ThemedButton(
                    onClick = {
                        if (blocked) host.session.unmuteEntity(id, openName)
                        else host.session.muteEntity(id, openName, isObject = false)
                    },
                    variant = ThemedButtonVariant.TEXT,
                ) {
                    Text(
                        text = if (blocked) stringResource(R.string.chat_action_unblock) else stringResource(R.string.chat_action_block),
                        color = if (blocked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
        Transcript(
            lines = lines,
            modifier = Modifier.weight(1f),
            onLinkClick = { uri, sender -> host.handleViewerUri(uri, sourceLabel = sender) },
            resolveAgentName = { host.session.knownName(it) },
            resolveGroupName = { gid -> host.session.groups.value.firstOrNull { it.id == gid }?.name },
        )
        if (peerIsTyping) {
            Text(
                text = stringResource(R.string.social_chat_is_typing, openName),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .testTag("im_typing_indicator"),
            )
        }
        Composer(
            text = text,
            onText = { text = it },
            hint = stringResource(R.string.chat_message_hint, openName),
            onFocusChange = { host.worldInput.textInputFocused = it },
        ) { host.session.sendInstantMessage(id, text, peerName = openName); text = "" }
    }
}

/**
 * Pure thread-title resolver for 1-to-1 IM conversations so unreplied outgoing threads
 * display the resolved recipient name instead of the local resident's own name.
 */
internal fun resolveImThreadTitle(
    threadEntries: List<ChatEntry>,
    otherId: UUID?,
    knownNames: Map<UUID, String>,
    friends: List<app.linkpoint.core.model.Friend>,
): String =
    threadEntries.lastOrNull { !it.outgoing }?.fromName?.takeIf { it.isNotBlank() }
        ?: threadEntries.lastOrNull { !it.peerName.isNullOrBlank() }?.peerName
        ?: otherId?.let { knownNames[it] }?.takeIf { it.isNotBlank() }
        ?: otherId?.let { id -> friends.firstOrNull { it.id == id }?.name }?.takeIf { it.isNotBlank() }
        ?: "—"

/**
 * Dedicated group chat sessions tab (`Local` / `Messages` / `Groups`).
 * Starts group sessions lazily on demand when a group conversation is opened, keeps group
 * messages separate from direct 1-to-1 resident IMs, and exposes the session's group notices.
 */
@Composable
private fun GroupsChat(host: ViewerHost, groupTarget: Pair<UUID, String>?) {
    val groups by host.session.groups.collectAsState()
    val groupChat by host.session.groupChat.collectAsState()
    val mutedIds by host.session.mutedIds.collectAsState()
    val activeSessions by host.session.activeGroupSessions.collectAsState()
    val groupNotices by host.session.groupNotices.collectAsState()
    val groupNoticeTarget by host.groupNoticeTarget.collectAsState()
    val unreadGroups by host.session.unreadGroupCounts.collectAsState()
    val unreadGroupNotices by host.session.unreadGroupNoticeCounts.collectAsState()

    val groupCoalescer = remember { ChatAnnouncementCoalescer() }
    var groupLiveAnnouncement by remember { mutableStateOf("") }
    var groupPendingVersion by remember { mutableIntStateOf(0) }
    val groupNames = remember(groups) { groups.associate { it.id to it.name } }
    val allGroupEntries = remember(groupChat) {
        groupChat.values.flatten().sortedBy { it.id }
    }

    LaunchedEffect(allGroupEntries, groupNames, mutedIds) {
        if (groupCoalescer.ingestGroupChat(allGroupEntries, groupNames, mutedIds)) {
            val now = System.currentTimeMillis()
            val immediate = groupCoalescer.flush(now)
            if (immediate != null) {
                groupLiveAnnouncement = immediate
            } else {
                groupPendingVersion++
            }
        }
    }

    LaunchedEffect(groupPendingVersion) {
        if (groupCoalescer.hasPending) {
            val waitMs = groupCoalescer.remainingDelayMs(System.currentTimeMillis())
            if (waitMs > 0L) delay(waitMs)
            groupCoalescer.flush(System.currentTimeMillis(), force = true)?.let {
                groupLiveAnnouncement = it
            }
        }
    }

    var openGroupId by remember { mutableStateOf<UUID?>(null) }
    var openGroupName by remember { mutableStateOf("") }

    LaunchedEffect(groupTarget) {
        groupTarget?.let { (gid, gname) ->
            openGroupId = gid
            openGroupName = gname
            host.groupTarget.value = null
        }
    }
    LaunchedEffect(openGroupId) {
        val currentGroupId = openGroupId
        host.setActiveChatView(
            if (currentGroupId != null) ActiveChatView.GroupChat(currentGroupId) else ActiveChatView.None,
        )
    }

    val gid = openGroupId
    BackHandler(enabled = gid != null) { openGroupId = null }

    if (groupLiveAnnouncement.isNotBlank()) {
        Box(
            modifier = Modifier
                .size(1.dp)
                .linkpointPoliteStatus(groupLiveAnnouncement)
                .testTag("group_chat_live_region"),
        )
    }

    if (gid == null) {
        val allGroups = remember(groups, groupChat, activeSessions, groupNotices) {
            val byId = LinkedHashMap<UUID, GroupInfo>()
            groups.forEach { byId[it.id] = it }
            (activeSessions + groupChat.keys + groupNotices.map { it.groupId }).forEach { extraId ->
                if (!byId.containsKey(extraId)) {
                    val fallbackName = groupNotices.firstOrNull { it.groupId == extraId }?.groupName ?: "—"
                    byId[extraId] = GroupInfo(extraId, fallbackName, acceptNotices = true)
                }
            }
            byId.values.toList()
        }

        if (allGroups.isEmpty()) {
            Empty(stringResource(R.string.chat_group_empty))
            return
        }

        LazyColumn(Modifier.fillMaxSize().testTag("group_conversations_list")) {
            items(allGroups, key = { it.id }) { g ->
                val messages = groupChat[g.id].orEmpty()
                val last = messages.lastOrNull()
                val isActive = g.id in activeSessions
                val noticeCount = groupNotices.count { it.groupId == g.id }
                val groupUnread = (unreadGroups[g.id] ?: 0) + (unreadGroupNotices[g.id] ?: 0)
                val preview = when {
                    last != null -> "${last.fromName}: ${last.text}"
                    isActive -> stringResource(R.string.chat_group_session_active_preview)
                    else -> stringResource(R.string.chat_group_tap_to_join_preview)
                }
                SafeListItem(
                    leadingContent = {
                        Icon(
                            Icons.Filled.Groups,
                            contentDescription = null,
                            tint = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    headlineContent = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = g.name.ifBlank { "—" },
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            LinkpointBadge(count = groupUnread)
                        }
                    },
                    supportingContent = {
                        Text(preview, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    trailingContent = if (noticeCount > 0 || isActive) {
                        {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (noticeCount > 0) {
                                    Surface(
                                        shape = MaterialTheme.shapes.extraSmall,
                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    ) {
                                        Text(
                                            text = pluralStringResource(R.plurals.chat_group_notice_count, noticeCount, noticeCount),
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                                if (isActive) {
                                    Surface(
                                        shape = MaterialTheme.shapes.extraSmall,
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    ) {
                                        Text(
                                            text = stringResource(R.string.social_chat_live),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }
                        }
                    } else null,
                    modifier = Modifier
                        .clickable(role = Role.Button) {
                            openGroupId = g.id
                            openGroupName = g.name
                        }
                        .testTag("group_chat_item_${g.id}"),
                )
            }
        }
        return
    }

    // Lazily start the group session on demand when opened and mark its messages read.
    val currentGroupUnread = unreadGroups[gid] ?: 0
    LaunchedEffect(gid) {
        host.session.markGroupChatRead(gid)
        host.session.startGroupSession(gid)
    }
    LaunchedEffect(gid, currentGroupUnread) {
        if (currentGroupUnread > 0) {
            host.session.markGroupChatRead(gid)
        }
    }

    val resolvedGroupName = groups.firstOrNull { it.id == gid }?.name?.takeIf { it.isNotBlank() }
        ?: openGroupName.ifBlank { "—" }
    val lines = groupChat[gid].orEmpty()
    val sessionNotices = remember(groupNotices, gid) { groupNotices.filter { it.groupId == gid } }
    val hasPendingNoticeAttachment = sessionNotices.any {
        it.hasAttachment && it.attachmentState == NoticeAttachmentState.AVAILABLE
    }
    var showNotices by rememberSaveable(gid) { mutableStateOf(false) }
    LaunchedEffect(hasPendingNoticeAttachment) {
        if (hasPendingNoticeAttachment) showNotices = true
    }
    LaunchedEffect(gid, groupNoticeTarget) {
        if (groupNoticeTarget == gid) {
            showNotices = true
            host.groupNoticeTarget.value = null
        }
    }
    LaunchedEffect(gid, showNotices, sessionNotices.size) {
        if (showNotices) {
            host.session.markGroupNoticesRead(gid)
        }
    }

    var text by remember(gid) { mutableStateOf("") }
    val groupCtx = LocalContext.current
    val groupScope = rememberCoroutineScope()
    val groupMicPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (!granted) host.session.voice.setMicrophoneMuted(true)
        groupScope.launch {
            try {
                host.session.startVoiceCall(
                    sessionId = gid,
                    label = resolvedGroupName,
                    isGroupCall = true,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    Column(Modifier.fillMaxSize().testTag("group_session_view")) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = { openGroupId = null },
                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.chat_action_back_cd))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = resolvedGroupName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (gid in activeSessions) {
                        stringResource(R.string.chat_group_session_active)
                    } else {
                        stringResource(R.string.chat_group_session_starting)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.linkpointPoliteStatus(),
                )
            }
            IconButton(
                onClick = {
                    val hasMic = ContextCompat.checkSelfPermission(
                        groupCtx,
                        Manifest.permission.RECORD_AUDIO,
                    ) == PackageManager.PERMISSION_GRANTED
                    if (hasMic) {
                        groupScope.launch {
                            try {
                                host.session.startVoiceCall(
                                    sessionId = gid,
                                    label = resolvedGroupName,
                                    isGroupCall = true,
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                            }
                        }
                    } else {
                        groupMicPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("group_voice_call_button"),
            ) {
                Icon(
                    imageVector = Icons.Filled.Call,
                    contentDescription = stringResource(R.string.social_voice_start_call_cd, resolvedGroupName),
                )
            }
            ThemedButton(
                onClick = { showNotices = !showNotices },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_session_notices_toggle"),
                variant = ThemedButtonVariant.TEXT,
            ) {
                Icon(Icons.Filled.Campaign, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(pluralStringResource(R.plurals.chat_group_notices_button, sessionNotices.size, sessionNotices.size))
            }
            if (gid in activeSessions) {
                ThemedButton(
                    onClick = {
                        host.session.leaveGroupSession(gid)
                        openGroupId = null
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("group_session_leave_button"),
                    variant = ThemedButtonVariant.TEXT,
                ) {
                    Text(stringResource(R.string.social_chat_leave))
                }
            }
        }

        if (showNotices) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 260.dp)
                    .testTag("group_session_notice_list"),
            ) {
                if (sessionNotices.isEmpty()) {
                    Text(
                        text = stringResource(R.string.social_chat_no_notices_received_in_during, resolvedGroupName),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp),
                    )
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(sessionNotices, key = { it.id }) { notice ->
                            GroupNoticeCard(notice = notice, host = host, showGroupName = false)
                        }
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }

        GroupTranscript(
            lines = lines,
            modifier = Modifier.weight(1f),
            onOpenProfile = { senderId, senderName -> host.openProfile(senderId, senderName) },
            onLinkClick = { uri, sender -> host.handleViewerUri(uri, sourceLabel = sender) },
            resolveAgentName = { host.session.knownName(it) },
            resolveGroupName = { id -> host.session.groups.value.firstOrNull { it.id == id }?.name },
        )
        Composer(
            text = text,
            onText = { text = it },
            hint = stringResource(R.string.chat_message_hint, resolvedGroupName),
            onFocusChange = { host.worldInput.textInputFocused = it },
        ) {
            host.session.sendGroupChat(gid, text)
            text = ""
        }
    }
}

@Composable
private fun GroupTranscript(
    lines: List<GroupChatEntry>,
    modifier: Modifier,
    onOpenProfile: ((id: UUID, name: String) -> Unit)? = null,
    onLinkClick: ((uri: String, sender: String) -> Unit)? = null,
    resolveAgentName: ((UUID) -> String?)? = null,
    resolveGroupName: ((UUID) -> String?)? = null,
) {
    val state = rememberLazyListState()
    val imeOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    LaunchedEffect(lines.size, imeOpen) {
        if (lines.isNotEmpty()) state.animateScrollToItem(lines.lastIndex)
    }
    if (lines.isEmpty()) {
        Box(modifier) { Empty("Group session joined. Messages sent while you are connected appear here.") }
        return
    }
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        state = state,
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(lines, key = { it.id }) { e ->
            val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(e.timestampMs))
            val prefix = if (e.outgoing) "You" else "Incoming"
            val sender = e.fromName.trim()
            val header = if (sender.isEmpty() || sender.equals(prefix, ignoreCase = true)) prefix else "$prefix · $sender"
            val speakerId = e.fromId?.takeUnless { it == app.linkpoint.core.net.Messages.NULL_UUID }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                ) {
                    Row(
                        modifier = Modifier.semantics(mergeDescendants = true) {},
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = header,
                            fontWeight = FontWeight.Bold,
                            color = if (e.outgoing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = time,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    LinkifiedMessageText(
                        messageId = e.id,
                        rawText = e.text,
                        onLinkClick = { uri -> onLinkClick?.invoke(uri, header) },
                        resolveAgentName = resolveAgentName,
                        resolveGroupName = resolveGroupName,
                    )
                }
                if (onOpenProfile != null && speakerId != null) {
                    IconButton(
                        onClick = { onOpenProfile(speakerId, sender.ifBlank { "Resident" }) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("group_sender_profile_${e.id}"),
                    ) {
                        Icon(
                            Icons.Filled.Person,
                            contentDescription = "Open profile for ${sender.ifBlank { "Resident" }}",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Transcript(
    lines: List<ChatEntry>,
    modifier: Modifier,
    selfId: UUID? = null,
    mutedIds: Set<UUID> = emptySet(),
    onToggleBlock: ((id: UUID, name: String, isObject: Boolean, currentlyMuted: Boolean) -> Unit)? = null,
    onOpenProfile: ((id: UUID, name: String) -> Unit)? = null,
    onLinkClick: ((uri: String, sender: String) -> Unit)? = null,
    resolveAgentName: ((UUID) -> String?)? = null,
    resolveGroupName: ((UUID) -> String?)? = null,
) {
    val state = rememberLazyListState()
    val imeOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    LaunchedEffect(lines.size, imeOpen) {
        if (lines.isNotEmpty()) state.animateScrollToItem(lines.lastIndex)
    }
    if (lines.isEmpty()) { Box(modifier) { Empty("Nothing yet.") }; return }
    LazyColumn(modifier.fillMaxWidth(), state = state, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(lines, key = { it.id }) { e ->
            val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(e.timestampMs))
            val senderId = e.fromId?.takeUnless { it == app.linkpoint.core.net.Messages.NULL_UUID }
            val canBlock = onToggleBlock != null && !e.outgoing && e.kind != ChatKind.SYSTEM && senderId != null && senderId != selfId
            val canOpenProfile = onOpenProfile != null && e.kind == ChatKind.LOCAL && senderId != null
            val isMuted = senderId != null && senderId in mutedIds
            val senderHeader = AccessibleControlsDefaults.formatChatSenderHeader(e)
            val bodyText = AccessibleControlsDefaults.formatChatBodyText(e)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                ) {
                    Row(
                        modifier = Modifier.semantics(mergeDescendants = true) {},
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = senderHeader,
                            fontWeight = FontWeight.Bold,
                            color = if (e.outgoing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = time,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    LinkifiedMessageText(
                        messageId = e.id,
                        rawText = bodyText,
                        onLinkClick = { uri -> onLinkClick?.invoke(uri, senderHeader) },
                        resolveAgentName = resolveAgentName,
                        resolveGroupName = resolveGroupName,
                    )
                }
                if (canOpenProfile) {
                    IconButton(
                        onClick = { onOpenProfile(senderId, e.fromName) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("chat_sender_profile_${e.id}"),
                    ) {
                        Icon(
                            Icons.Filled.Person,
                            contentDescription = "Open profile for ${e.fromName}",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                if (canBlock) {
                    val actionLabel = if (isMuted) "Unblock" else "Block"
                    ThemedButton(
                        onClick = {
                            onToggleBlock(senderId, e.fromName, e.kind == ChatKind.OBJECT_IM, isMuted)
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics {
                                contentDescription = "$actionLabel ${e.fromName}"
                            },
                        variant = ThemedButtonVariant.TEXT,
                    ) {
                        Text(
                            text = actionLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isMuted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Composer(
    text: String,
    onText: (String) -> Unit,
    hint: String,
    onFocusChange: (Boolean) -> Unit = {},
    leadingControl: (@Composable () -> Unit)? = null,
    onSend: () -> Unit,
) {
    var isFocused by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose {
            if (isFocused) onFocusChange(false)
        }
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("chat_composer_bar"),
    ) {
        Column(Modifier.fillMaxWidth()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                leadingControl?.invoke()
                ThemedTextField(
                    value = text,
                    onValueChange = onText,
                    placeholder = {
                        Text(
                            text = hint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    shape = MaterialTheme.shapes.medium,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            if (text.isNotBlank()) onSend()
                        },
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .onFocusChanged {
                            isFocused = it.isFocused
                            onFocusChange(it.isFocused)
                        }
                        .testTag("chat_composer_input"),
                    maxLines = 4,
                )
                IconButton(
                    onClick = onSend,
                    enabled = text.isNotBlank(),
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("chat_composer_send"),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, "Send")
                }
            }
        }
    }
}

@Composable
fun Empty(message: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
