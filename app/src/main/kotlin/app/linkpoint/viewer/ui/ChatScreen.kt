package app.linkpoint.viewer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.ChatAnnouncementCoalescer
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(host: ViewerHost) {
    val chat by host.session.chat.collectAsState()
    val mutedIds by host.session.mutedIds.collectAsState()
    val target by host.imTarget.collectAsState()
    var mode by rememberSaveable { mutableIntStateOf(0) }
    val coalescer = remember { ChatAnnouncementCoalescer() }
    var liveAnnouncement by remember { mutableStateOf("") }
    var pendingVersion by remember { mutableIntStateOf(0) }

    LaunchedEffect(target) { if (target != null) mode = 1 }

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

    Box(Modifier.fillMaxSize()) {
        if (liveAnnouncement.isNotBlank()) {
            Box(
                modifier = Modifier
                    .size(1.dp)
                    .linkpointPoliteStatus(liveAnnouncement),
            )
        }
        Column(Modifier.fillMaxSize()) {
            SecondaryTabRow(selectedTabIndex = mode) {
                Tab(mode == 0, { mode = 0 }, text = { Text("Local") })
                Tab(mode == 1, { mode = 1 }, text = { Text("Messages") })
            }
            if (mode == 0) LocalChat(host, chat.filter { it.kind == ChatKind.LOCAL || it.kind == ChatKind.OBJECT_IM || it.kind == ChatKind.SYSTEM })
            else Messages(host, chat.filter { it.kind == ChatKind.IM }, target)
        }
    }
}

@Composable
private fun LocalChat(host: ViewerHost, lines: List<ChatEntry>) {
    val mutedIds by host.session.mutedIds.collectAsState()
    var text by remember { mutableStateOf("") }
    var shout by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Transcript(
            lines = lines,
            modifier = Modifier.weight(1f),
            selfId = host.session.selfId,
            mutedIds = mutedIds,
            onToggleBlock = { id, name, isObject, currentlyMuted ->
                if (currentlyMuted) host.session.unmuteEntity(id, name)
                else host.session.muteEntity(id, name, isObject = isObject)
            },
        )
        Composer(
            text = text,
            onText = { text = it },
            hint = "Say something nearby",
            onFocusChange = { host.worldInput.textInputFocused = it },
        ) {
            host.session.sendChat(text, if (shout) 2 else 1)
            text = ""
        }
        ThemedSwitchRow(
            title = "Shout",
            checked = shout,
            onCheckedChange = { shout = it },
            modifier = Modifier
                .padding(horizontal = 12.dp)
                .testTag("chat_shout_switch"),
        )
    }
}

@Composable
private fun Messages(host: ViewerHost, ims: List<ChatEntry>, target: Pair<UUID, String>?) {
    val mutedIds by host.session.mutedIds.collectAsState()
    var openId by remember { mutableStateOf<UUID?>(null) }
    var openName by remember { mutableStateOf("") }
    LaunchedEffect(target) { target?.let { openId = it.first; openName = it.second; host.imTarget.value = null } }

    val id = openId
    BackHandler(enabled = id != null) { openId = null }
    if (id == null) {
        val convos = ims.groupBy { it.sessionId }.values.map { it.last() }.sortedByDescending { it.timestampMs }
        if (convos.isEmpty()) { Empty("No messages yet. Open someone from People to start one."); return }
        LazyColumn(Modifier.fillMaxSize()) {
            items(convos, key = { it.sessionId!! }) { last ->
                val other = last.fromId
                val name = ims.lastOrNull { it.sessionId == last.sessionId && !it.outgoing }?.fromName ?: last.fromName
                val blocked = other != null && other in mutedIds
                ListItem(
                    headlineContent = { Text(if (blocked) "$name · Blocked" else name, fontWeight = FontWeight.SemiBold) },
                    supportingContent = { Text(last.text, maxLines = 1) },
                    trailingContent = if (other != null && other != host.session.selfId) {
                        {
                            TextButton(
                                onClick = {
                                    if (blocked) host.session.unmuteEntity(other, name)
                                    else host.session.muteEntity(other, name, isObject = false)
                                },
                            ) { Text(if (blocked) "Unblock" else "Block") }
                        }
                    } else null,
                    modifier = Modifier.clickable(role = Role.Button) { openId = other; openName = name },
                )
            }
        }
        return
    }
    val me = host.session.selfId
    val sid = me?.let { app.linkpoint.core.net.Messages.imSessionId(it, id) }
    val lines = ims.filter { it.sessionId == sid }
    val blocked = id in mutedIds
    var text by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton({ openId = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text(openName, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (id != me) {
                TextButton(
                    onClick = {
                        if (blocked) host.session.unmuteEntity(id, openName)
                        else host.session.muteEntity(id, openName, isObject = false)
                    },
                ) {
                    Text(
                        text = if (blocked) "Unblock" else "Block",
                        color = if (blocked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
        Transcript(lines, Modifier.weight(1f))
        Composer(
            text = text,
            onText = { text = it },
            hint = "Message $openName",
            onFocusChange = { host.worldInput.textInputFocused = it },
        ) { host.session.sendInstantMessage(id, text); text = "" }
    }
}

@Composable
private fun Transcript(
    lines: List<ChatEntry>,
    modifier: Modifier,
    selfId: UUID? = null,
    mutedIds: Set<UUID> = emptySet(),
    onToggleBlock: ((id: UUID, name: String, isObject: Boolean, currentlyMuted: Boolean) -> Unit)? = null,
) {
    val state = rememberLazyListState()
    LaunchedEffect(lines.size) { if (lines.isNotEmpty()) state.animateScrollToItem(lines.lastIndex) }
    if (lines.isEmpty()) { Box(modifier) { Empty("Nothing yet.") }; return }
    LazyColumn(modifier.fillMaxWidth(), state = state, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(lines, key = { it.id }) { e ->
            val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(e.timestampMs))
            val senderId = e.fromId
            val canBlock = onToggleBlock != null && !e.outgoing && e.kind != ChatKind.SYSTEM && senderId != null && senderId != selfId
            val isMuted = senderId != null && senderId in mutedIds
            val senderHeader = AccessibleControlsDefaults.formatChatSenderHeader(e)
            val bodyText = AccessibleControlsDefaults.formatChatBodyText(e)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .semantics(mergeDescendants = true) {},
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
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
                    Text(bodyText)
                }
                if (canBlock) {
                    val actionLabel = if (isMuted) "Unblock" else "Block"
                    TextButton(
                        onClick = {
                            onToggleBlock(senderId, e.fromName, e.kind == ChatKind.OBJECT_IM, isMuted)
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics {
                                contentDescription = "$actionLabel ${e.fromName}"
                            },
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
    onSend: () -> Unit,
) {
    var isFocused by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose {
            if (isFocused) onFocusChange(false)
        }
    }
    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = text,
            onValueChange = onText,
            label = { Text(hint) },
            modifier = Modifier
                .weight(1f)
                .onFocusChanged {
                    isFocused = it.isFocused
                    onFocusChange(it.isFocused)
                },
            maxLines = 4,
        )
        IconButton(onClick = onSend, enabled = text.isNotBlank()) { Icon(Icons.AutoMirrored.Filled.Send, "Send") }
    }
}

@Composable
fun Empty(message: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
