package app.linkpoint.viewer.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.worldTextInputFocus

/** Second Life local chat transmission range modes (`ChatFromViewer` type byte). */
enum class LocalChatRange(
    val chatType: Int,
    val shortLabel: String,
    val placeholder: String,
) {
    SAY(chatType = 1, shortLabel = "Say", placeholder = "Say in local chat…"),
    SHOUT(chatType = 2, shortLabel = "Shout", placeholder = "Shout in local chat…"),
    WHISPER(chatType = 0, shortLabel = "Whisper", placeholder = "Whisper in local chat…"),
    ;

    fun next(): LocalChatRange = when (this) {
        SAY -> SHOUT
        SHOUT -> WHISPER
        WHISPER -> SAY
    }
}

/** Parsed local chat payload supporting optional `/channel message` prefix (e.g. `/1 dance`). */
data class ParsedLocalChatCommand(
    val message: String,
    val chatType: Int,
    val channel: Int,
)

/**
 * Parses a raw 3D local chat bar string into a simulator-ready message, chat type, and channel.
 * Standard SL `/<int> <text>` sends `<text>` on `<int>` (positive or negative channels).
 * Plain text or non-channel slash text (e.g. `/me waves`) remains on channel `0`.
 */
fun parseLocalChatCommand(
    raw: String,
    range: LocalChatRange = LocalChatRange.SAY,
): ParsedLocalChatCommand? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    if (trimmed.startsWith("/")) {
        val spaceIdx = trimmed.indexOf(' ')
        if (spaceIdx < 0) {
            // Bare channel prefix (e.g. "/1") with no message body should not fall back to channel 0.
            if (trimmed.length > 1 && trimmed.substring(1).toIntOrNull() != null) return null
        } else if (spaceIdx > 1) {
            val chToken = trimmed.substring(1, spaceIdx)
            val parsedChannel = chToken.toIntOrNull()
            if (parsedChannel != null) {
                val body = trimmed.substring(spaceIdx + 1).trim()
                if (body.isEmpty()) return null
                return ParsedLocalChatCommand(
                    message = body,
                    chatType = range.chatType,
                    channel = parsedChannel,
                )
            }
        }
    }
    return ParsedLocalChatCommand(
        message = trimmed,
        chatType = range.chatType,
        channel = 0,
    )
}

/**
 * Persistent bottom local-chat dock for the 3D `WorldScreen`.
 * Lets residents speak in local chat (`Say`, `Shout`, `Whisper`, or `/channel`), view recent
 * nearby lines in a compact collapsible feed, and always stays flush above the soft keyboard
 * via the host shell's edge-to-edge IME insets.
 */
@Composable
fun WorldChatBar(
    host: ViewerHost,
    focusRequester: FocusRequester,
    onOpenFullChat: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val pack = LocalLinkpointLayout.current
    val performHaptic = rememberHapticPerformer()
    val focusManager = LocalFocusManager.current

    val allChat by host.session.chat.collectAsState()
    val mutedIds by host.session.mutedIds.collectAsState()
    val connState by host.session.state.collectAsState()

    val recentLocalLines = remember(allChat, mutedIds) {
        allChat
            .asSequence()
            .filter { it.kind == ChatKind.LOCAL || it.kind == ChatKind.OBJECT_IM || it.kind == ChatKind.SYSTEM }
            .filter { entry -> entry.fromId == null || entry.fromId !in mutedIds }
            .toList()
            .takeLast(12)
    }

    var text by rememberSaveable { mutableStateOf("") }
    var range by rememberSaveable { mutableStateOf(LocalChatRange.SAY) }
    var showFeed by rememberSaveable { mutableStateOf(false) }
    var inputFocused by remember { mutableStateOf(false) }

    val shape: Shape = when (pack.navChrome) {
        NavChrome.TOP_PIVOT -> RectangleShape
        NavChrome.LCARS_SPLIT_FRAME -> RoundedCornerShape(
            topStart = 20.dp,
            bottomStart = 20.dp,
            topEnd = 10.dp,
            bottomEnd = 10.dp,
        )
        NavChrome.BOTTOM_TERMINAL, NavChrome.BOTTOM_EDITORIAL -> RoundedCornerShape(2.dp)
        NavChrome.LEFT_RAIL -> RoundedCornerShape(6.dp)
        NavChrome.ORBITAL_HUD -> RoundedCornerShape(999.dp)
        NavChrome.COMPACT_DOCK -> RoundedCornerShape(pack.cornerMedium)
        NavChrome.BOTTOM_DOCK -> RoundedCornerShape(pack.cornerLarge)
    }

    val feedShape: Shape = when (pack.navChrome) {
        NavChrome.TOP_PIVOT -> RectangleShape
        NavChrome.BOTTOM_TERMINAL, NavChrome.BOTTOM_EDITORIAL -> RoundedCornerShape(2.dp)
        NavChrome.LCARS_SPLIT_FRAME -> RoundedCornerShape(topStart = 16.dp, topEnd = 8.dp, bottomStart = 8.dp, bottomEnd = 8.dp)
        else -> RoundedCornerShape(pack.cornerMedium)
    }

    val containerColor = when (pack.navChrome) {
        NavChrome.LCARS_SPLIT_FRAME -> Color.Black.copy(alpha = 0.88f)
        NavChrome.BOTTOM_TERMINAL -> cs.background.copy(alpha = 0.90f)
        NavChrome.ORBITAL_HUD -> cs.surfaceContainerHigh.copy(alpha = 0.88f)
        else -> cs.surfaceContainer.copy(alpha = 0.90f)
    }

    val border: BorderStroke = when (pack.navChrome) {
        NavChrome.BOTTOM_TERMINAL -> BorderStroke(1.dp, if (inputFocused) cs.primary else cs.primary.copy(alpha = 0.55f))
        NavChrome.LCARS_SPLIT_FRAME -> BorderStroke(1.5.dp, if (inputFocused) cs.primary else cs.secondary.copy(alpha = 0.7f))
        NavChrome.ORBITAL_HUD -> BorderStroke(1.dp, if (inputFocused) cs.primary else cs.primary.copy(alpha = 0.45f))
        else -> BorderStroke(1.dp, if (inputFocused) cs.primary else cs.outlineVariant.copy(alpha = 0.75f))
    }

    val canSend = connState == ConnectionState.CONNECTED && text.isNotBlank()

    fun sendCurrentMessage() {
        val parsed = parseLocalChatCommand(text, range) ?: return
        if (connState != ConnectionState.CONNECTED) return
        runCatching {
            host.session.sendChat(
                text = parsed.message,
                chatType = parsed.chatType,
                channel = parsed.channel,
            )
        }.onSuccess {
            performHaptic(HapticEffect.CONFIRM)
            text = ""
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("world_chat_bar"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Collapsible compact recent local chat overlay directly above the 3D chat bar.
        AnimatedVisibility(
            visible = showFeed,
            enter = fadeIn() + expandVertically(expandFrom = Alignment.Bottom),
            exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Bottom),
        ) {
            WorldChatMiniFeed(
                lines = recentLocalLines,
                containerColor = containerColor,
                border = border,
                shape = feedShape,
                onOpenFullChat = {
                    focusManager.clearFocus()
                    onOpenFullChat()
                },
            )
        }

        Surface(
            shape = shape,
            color = containerColor,
            contentColor = cs.onSurface,
            border = border,
            tonalElevation = if (pack.navChrome == NavChrome.BOTTOM_DOCK || pack.navChrome == NavChrome.ORBITAL_HUD) 4.dp else 0.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                // Toggle recent local chat mini-feed overlay
                IconButton(
                    onClick = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        showFeed = !showFeed
                    },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("world_chat_history_toggle"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Chat,
                        contentDescription = if (showFeed) "Hide recent local chat" else "Show recent local chat",
                        tint = if (showFeed) cs.primary else cs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }

                // Cycle Say / Shout / Whisper local range
                val rangeAccent = when (range) {
                    LocalChatRange.SAY -> cs.primaryContainer
                    LocalChatRange.SHOUT -> cs.tertiaryContainer
                    LocalChatRange.WHISPER -> cs.secondaryContainer
                }
                val rangeOnAccent = when (range) {
                    LocalChatRange.SAY -> cs.onPrimaryContainer
                    LocalChatRange.SHOUT -> cs.onTertiaryContainer
                    LocalChatRange.WHISPER -> cs.onSecondaryContainer
                }
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button) {
                            performHaptic(HapticEffect.CHIP_TAP)
                            range = range.next()
                        }
                        .semantics {
                            contentDescription = "Chat range: ${range.shortLabel}. Double tap to switch."
                        }
                        .padding(horizontal = 2.dp, vertical = 8.dp)
                        .testTag("world_chat_range_toggle"),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = rangeAccent,
                        contentColor = rangeOnAccent,
                    ) {
                        Text(
                            text = if (pack.uppercaseHeaders) range.shortLabel.uppercase() else range.shortLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                        )
                    }
                }

                // Local chat text field
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (text.isEmpty()) {
                        Text(
                            text = range.placeholder,
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant.copy(alpha = 0.8f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = cs.onSurface),
                        cursorBrush = SolidColor(cs.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(
                            onSend = {
                                if (canSend) sendCurrentMessage()
                            },
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                            .worldTextInputFocus(host.worldInput)
                            .onFocusChanged { inputFocused = it.isFocused }
                            .semantics {
                                contentDescription = range.placeholder
                            }
                            .testTag("world_chat_input"),
                    )
                }

                // Send button
                IconButton(
                    onClick = { sendCurrentMessage() },
                    enabled = canSend,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("world_chat_send"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send local chat",
                        tint = if (canSend) cs.primary else cs.onSurfaceVariant.copy(alpha = 0.45f),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun WorldChatMiniFeed(
    lines: List<ChatEntry>,
    containerColor: Color,
    border: BorderStroke,
    shape: Shape,
    onOpenFullChat: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val listState = rememberLazyListState()
    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) {
            listState.scrollToItem(lines.lastIndex)
        }
    }
    Surface(
        shape = shape,
        color = containerColor,
        contentColor = cs.onSurface,
        border = border,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("world_chat_feed"),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(cs.surfaceContainerHighest.copy(alpha = 0.35f))
                    .padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Local Chat",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.primary,
                )
                TextButton(
                    onClick = onOpenFullChat,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("world_chat_open_full"),
                ) {
                    Text("Full Chat", style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))
            if (lines.isEmpty()) {
                Text(
                    text = "No nearby chat yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 144.dp)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(lines, key = { it.id }) { entry ->
                        val sender = AccessibleControlsDefaults.formatChatSenderHeader(entry)
                        val body = AccessibleControlsDefaults.formatChatBodyText(entry)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "$sender:",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (entry.outgoing) cs.primary else cs.tertiary,
                                maxLines = 1,
                            )
                            Text(
                                text = body,
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}
