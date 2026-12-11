package app.linkpoint.viewer.ui

import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.R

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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.ChamferedCornerShape
import app.linkpoint.viewer.ui.components.ChatAnnouncementCoalescer
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.bevel3DFrame
import app.linkpoint.viewer.ui.components.frutigerAeroGloss
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.themedLiquidGlass
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
 * Structured Lumiya/Second Life local chat slash-command action parsed from either the 3D
 * `WorldChatBar` or the full `ChatScreen` local chat composer.
 */
sealed class SlashCommandAction {
    data class TeleportLocalCoords(val x: Float, val y: Float, val z: Float?) : SlashCommandAction()
    data class TeleportDestination(
        val regionName: String,
        val x: Float = 128f,
        val y: Float = 128f,
        val z: Float = 25f,
    ) : SlashCommandAction()
    data object TeleportHome : SlashCommandAction()
    data object SetHomeHere : SlashCommandAction()
    data class CreateLandmarkHere(val name: String?) : SlashCommandAction()
    data class FollowResident(val query: String) : SlashCommandAction()
    data object StopAutoPilot : SlashCommandAction()
    data class LookAtResident(val query: String) : SlashCommandAction()
    data class SendChat(val message: String, val chatType: Int, val channel: Int) : SlashCommandAction()
}

/**
 * Parses Lumiya & Second Life viewer slash commands (`/tp`, `/home`, `/gth`, `/sethome`,
 * `/landmark`, `/follow`, `/stop`, `/lookat`, `/shout`, `/whisper`, `/say`, `/me`, and `/<channel>`)
 * into a [SlashCommandAction].
 */
fun parseViewerSlashCommand(
    raw: String,
    range: LocalChatRange = LocalChatRange.SAY,
): SlashCommandAction? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    if (!trimmed.startsWith("/")) {
        return SlashCommandAction.SendChat(
            message = trimmed,
            chatType = range.chatType,
            channel = 0,
        )
    }

    val spaceIdx = trimmed.indexOf(' ')
    val cmdToken = (if (spaceIdx < 0) trimmed.substring(1) else trimmed.substring(1, spaceIdx)).lowercase()
    val argText = if (spaceIdx < 0) "" else trimmed.substring(spaceIdx + 1).trim()

    when (cmdToken) {
        "home", "gth" -> if (argText.isEmpty()) return SlashCommandAction.TeleportHome
        "sethome" -> if (argText.isEmpty()) return SlashCommandAction.SetHomeHere
        "stop" -> if (argText.isEmpty()) return SlashCommandAction.StopAutoPilot
        "landmark", "lm" -> {
            return SlashCommandAction.CreateLandmarkHere(argText.takeIf { it.isNotEmpty() })
        }
        "follow" -> {
            if (argText.isEmpty()) return null
            return SlashCommandAction.FollowResident(argText)
        }
        "lookat" -> {
            if (argText.isEmpty()) return null
            return SlashCommandAction.LookAtResident(argText)
        }
        "shout" -> {
            if (argText.isEmpty()) return null
            return SlashCommandAction.SendChat(
                message = argText,
                chatType = LocalChatRange.SHOUT.chatType,
                channel = 0,
            )
        }
        "whisper" -> {
            if (argText.isEmpty()) return null
            return SlashCommandAction.SendChat(
                message = argText,
                chatType = LocalChatRange.WHISPER.chatType,
                channel = 0,
            )
        }
        "say" -> {
            if (argText.isEmpty()) return null
            return SlashCommandAction.SendChat(
                message = argText,
                chatType = LocalChatRange.SAY.chatType,
                channel = 0,
            )
        }
        "tp", "teleport" -> {
            if (argText.isEmpty()) return null
            return parseTeleportCommandArg(argText)
        }
    }

    val fallback = parseLocalChatCommand(trimmed, range) ?: return null
    return SlashCommandAction.SendChat(
        message = fallback.message,
        chatType = fallback.chatType,
        channel = fallback.channel,
    )
}

private fun parseTeleportCommandArg(argText: String): SlashCommandAction? {
    // 1. Check full SLurl or hop:// URI first.
    if (argText.contains("://", ignoreCase = true)) {
        SlurlParser.parse(argText)?.let { dest ->
            return SlashCommandAction.TeleportDestination(
                regionName = dest.region,
                x = dest.x.toFloat(),
                y = dest.y.toFloat(),
                z = dest.z.toFloat(),
            )
        }
    }

    // 2. Check numeric local coordinates: "/tp 128 128 30", "/tp 128,128,30", "/tp 128/128/30", or "/tp 128 128"
    val numericTokens = argText
        .split(Regex("[\\s,/]+"))
        .filter { it.isNotEmpty() }
    if (numericTokens.size in 2..3 && numericTokens.all { it.toFloatOrNull() != null }) {
        val x = numericTokens[0].toFloat()
        val y = numericTokens[1].toFloat()
        val z = numericTokens.getOrNull(2)?.toFloat()
        return SlashCommandAction.TeleportLocalCoords(x = x, y = y, z = z)
    }

    // 3. Check "RegionName/x/y/z" or "RegionName/x/y"
    if ('/' in argText) {
        val slashParts = argText.split('/').map { it.trim() }.filter { it.isNotEmpty() }
        if (slashParts.size >= 3) {
            val maybeX = slashParts.getOrNull(1)?.toFloatOrNull()
            val maybeY = slashParts.getOrNull(2)?.toFloatOrNull()
            val maybeZ = slashParts.getOrNull(3)?.toFloatOrNull() ?: 25f
            if (maybeX != null && maybeY != null) {
                return SlashCommandAction.TeleportDestination(
                    regionName = slashParts[0],
                    x = maybeX,
                    y = maybeY,
                    z = maybeZ,
                )
            }
        }
    }

    // 4. Check "RegionName x y [z]" where trailing 2 or 3 tokens are numeric
    val spaceTokens = argText.split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (spaceTokens.size >= 3) {
        val last = spaceTokens.last().toFloatOrNull()
        val prev = spaceTokens[spaceTokens.size - 2].toFloatOrNull()
        val prev2 = if (spaceTokens.size >= 4) spaceTokens[spaceTokens.size - 3].toFloatOrNull() else null
        if (last != null && prev != null && prev2 != null) {
            val regionName = spaceTokens.subList(0, spaceTokens.size - 3).joinToString(" ")
            if (regionName.isNotBlank()) {
                return SlashCommandAction.TeleportDestination(
                    regionName = regionName,
                    x = prev2,
                    y = prev,
                    z = last,
                )
            }
        } else if (last != null && prev != null) {
            val regionName = spaceTokens.subList(0, spaceTokens.size - 2).joinToString(" ")
            if (regionName.isNotBlank()) {
                return SlashCommandAction.TeleportDestination(
                    regionName = regionName,
                    x = prev,
                    y = last,
                    z = 25f,
                )
            }
        }
    }

    // 5. Otherwise treat as a region name at default center (128, 128, 25)
    return SlashCommandAction.TeleportDestination(regionName = argText)
}

/**
 * Structured outcome returned by [dispatchChatOrSlashCommand] so callers can announce valid
 * slash-command confirmations politely (`LiveRegionMode.Polite`), announce unmatched resident
 * queries or errors assertively (`LiveRegionMode.Assertive`), and preserve input text on error.
 */
sealed class SlashCommandDispatchResult {
    abstract val clearInput: Boolean

    data object Ignored : SlashCommandDispatchResult() {
        override val clearInput: Boolean = false
    }

    data object ChatSent : SlashCommandDispatchResult() {
        override val clearInput: Boolean = true
    }

    data class Status(val message: String) : SlashCommandDispatchResult() {
        override val clearInput: Boolean = true
    }

    data class Error(
        val message: String,
        override val clearInput: Boolean = false,
    ) : SlashCommandDispatchResult()
}

/**
 * Executes a parsed [SlashCommandAction] against [host] and returns a structured
 * [SlashCommandDispatchResult] for polite/assertive TalkBack announcements and input clearing.
 */
fun dispatchChatOrSlashCommand(
    host: ViewerHost,
    raw: String,
    range: LocalChatRange = LocalChatRange.SAY,
    scope: CoroutineScope? = null,
): SlashCommandDispatchResult = dispatchChatOrSlashCommandResult(
    session = host.session,
    raw = raw,
    range = range,
    scope = scope,
    onSendChat = { text, chatType, channel ->
        host.session.sendChat(text = text, chatType = chatType, channel = channel)
    },
    onFocusCameraTarget = { host.focusCameraTarget.value = it },
)

internal fun dispatchChatOrSlashCommand(
    session: ViewerSession,
    raw: String,
    range: LocalChatRange = LocalChatRange.SAY,
    scope: CoroutineScope? = null,
    onSendChat: (text: String, chatType: Int, channel: Int) -> Unit = { text, chatType, channel ->
        session.sendChat(text = text, chatType = chatType, channel = channel)
    },
    onFocusCameraTarget: (Vec3) -> Unit = {},
): Boolean = dispatchChatOrSlashCommandResult(
    session = session,
    raw = raw,
    range = range,
    scope = scope,
    onSendChat = onSendChat,
    onFocusCameraTarget = onFocusCameraTarget,
).clearInput

internal fun dispatchChatOrSlashCommandResult(
    session: ViewerSession,
    raw: String,
    range: LocalChatRange = LocalChatRange.SAY,
    scope: CoroutineScope? = null,
    onSendChat: (text: String, chatType: Int, channel: Int) -> Unit = { text, chatType, channel ->
        session.sendChat(text = text, chatType = chatType, channel = channel)
    },
    onFocusCameraTarget: (Vec3) -> Unit = {},
): SlashCommandDispatchResult {
    val action = parseViewerSlashCommand(raw, range) ?: return SlashCommandDispatchResult.Ignored
    if (session.state.value != ConnectionState.CONNECTED) return SlashCommandDispatchResult.Ignored
    return runCatching {
        when (action) {
            is SlashCommandAction.SendChat -> {
                onSendChat(
                    action.message,
                    action.chatType,
                    action.channel,
                )
                SlashCommandDispatchResult.ChatSent
            }
            is SlashCommandAction.TeleportLocalCoords -> {
                val targetZ = action.z ?: session.agentPosition.value?.z ?: 30f
                session.teleportLocal(action.x, action.y, targetZ)
                SlashCommandDispatchResult.Status(
                    "Teleporting to ${action.x.toInt()}, ${action.y.toInt()}, ${targetZ.toInt()}",
                )
            }
            is SlashCommandAction.TeleportDestination -> {
                if (scope != null) {
                    scope.launch {
                        runCatching {
                            session.teleport(
                                regionName = action.regionName,
                                x = action.x,
                                y = action.y,
                                z = action.z,
                            )
                        }.onFailure { err ->
                            if (err is CancellationException) throw err
                            val reason = err.message?.takeIf { it.isNotBlank() } ?: "Region lookup failed"
                            session.appendSystemMessage("Teleport to \"${action.regionName}\" failed: $reason")
                        }
                    }
                    SlashCommandDispatchResult.Status("Teleporting to ${action.regionName}")
                } else {
                    val curRegion = session.region.value?.name
                    if (curRegion != null && curRegion.equals(action.regionName, ignoreCase = true)) {
                        session.teleportLocal(action.x, action.y, action.z)
                        SlashCommandDispatchResult.Status("Teleporting to ${action.regionName}")
                    } else {
                        val msg = "Teleport to \"${action.regionName}\" could not be started"
                        session.appendSystemMessage(msg)
                        SlashCommandDispatchResult.Error(msg, clearInput = true)
                    }
                }
            }
            SlashCommandAction.TeleportHome -> {
                session.teleportHome()
                SlashCommandDispatchResult.Status("Teleporting home")
            }
            SlashCommandAction.SetHomeHere -> {
                session.setHomeHere()
                SlashCommandDispatchResult.Status("Home location set")
            }
            is SlashCommandAction.CreateLandmarkHere -> {
                session.createLandmarkHere(action.name)
                val label = action.name?.takeIf { it.isNotBlank() }
                SlashCommandDispatchResult.Status(
                    if (label != null) "Landmark \"$label\" created" else "Landmark created",
                )
            }
            SlashCommandAction.StopAutoPilot -> {
                session.stopAutoPilot("Auto-Pilot stopped")
                SlashCommandDispatchResult.Status("Auto-Pilot stopped")
            }
            is SlashCommandAction.FollowResident -> {
                val match = session.nearby.value.firstOrNull {
                    it.name?.contains(action.query, ignoreCase = true) == true
                }
                if (match != null) {
                    session.startFollowAvatar(match.id, match.name)
                    SlashCommandDispatchResult.Status("Following ${match.name ?: action.query}")
                } else {
                    SlashCommandDispatchResult.Error(
                        message = "No nearby resident matching \"${action.query}\"",
                        clearInput = false,
                    )
                }
            }
            is SlashCommandAction.LookAtResident -> {
                val match = session.nearby.value.firstOrNull {
                    it.name?.contains(action.query, ignoreCase = true) == true
                }
                if (match != null) {
                    val scenePos = session.scene.findByFullId(match.id)?.position
                    onFocusCameraTarget(
                        scenePos ?: Vec3(
                            match.x.toFloat(),
                            match.y.toFloat(),
                            match.z.toFloat(),
                        ),
                    )
                    SlashCommandDispatchResult.Status("Looking at ${match.name ?: action.query}")
                } else {
                    SlashCommandDispatchResult.Error(
                        message = "No nearby resident matching \"${action.query}\"",
                        clearInput = false,
                    )
                }
            }
        }
    }.getOrElse { err ->
        SlashCommandDispatchResult.Error(
            message = err.message?.takeIf { it.isNotBlank() } ?: "Command failed",
            clearInput = false,
        )
    }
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
    onMessageSent: () -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val pack = LocalLinkpointLayout.current
    val performHaptic = rememberHapticPerformer()
    val focusManager = LocalFocusManager.current

    val allChat by host.session.chat.collectAsState()
    val mutedIds by host.session.mutedIds.collectAsState()
    val connState by host.session.state.collectAsState()
    val chatScreenVisible by host.chatScreenVisible.collectAsState()

    val localLines = remember(allChat, mutedIds) {
        allChat
            .asSequence()
            .filter { it.kind == ChatKind.LOCAL || it.kind == ChatKind.OBJECT_IM || it.kind == ChatKind.SYSTEM }
            .filter { entry -> entry.fromId == null || entry.fromId !in mutedIds }
            .toList()
    }
    val recentLocalLines = remember(localLines) { localLines.takeLast(12) }

    var text by rememberSaveable { mutableStateOf("") }
    var range by rememberSaveable { mutableStateOf(LocalChatRange.SAY) }
    var showFeed by rememberSaveable { mutableStateOf(false) }
    var inputFocused by remember { mutableStateOf(false) }

    val coalescer = remember { ChatAnnouncementCoalescer() }
    var liveChatAnnouncement by remember { mutableStateOf("") }
    var pendingVersion by remember { mutableIntStateOf(0) }
    var slashStatusAnnouncement by remember { mutableStateOf("") }
    var slashErrorAnnouncement by remember { mutableStateOf("") }
    val suppressChatSpeech = inputFocused || chatScreenVisible

    LaunchedEffect(localLines, mutedIds, suppressChatSpeech) {
        if (coalescer.ingest(localLines, mutedIds, suppress = suppressChatSpeech)) {
            val now = System.currentTimeMillis()
            val immediate = coalescer.flush(now)
            if (immediate != null) {
                liveChatAnnouncement = immediate
            } else {
                pendingVersion++
            }
        }
    }

    LaunchedEffect(pendingVersion, suppressChatSpeech) {
        if (suppressChatSpeech) {
            coalescer.discardPending()
        } else if (coalescer.hasPending) {
            val waitMs = coalescer.remainingDelayMs(System.currentTimeMillis())
            if (waitMs > 0L) delay(waitMs)
            if (!inputFocused && !chatScreenVisible) {
                coalescer.flush(System.currentTimeMillis(), force = true)?.let {
                    liveChatAnnouncement = it
                }
            }
        }
    }

    val shape: Shape = when (pack.navChrome) {
        NavChrome.TOP_PIVOT, NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> RectangleShape
        NavChrome.LCARS_SPLIT_FRAME -> RoundedCornerShape(
            topStart = 20.dp,
            bottomStart = 20.dp,
            topEnd = 10.dp,
            bottomEnd = 10.dp,
        )
        NavChrome.BOTTOM_TERMINAL, NavChrome.BOTTOM_EDITORIAL, NavChrome.PIP_BOY -> RoundedCornerShape(2.dp)
        NavChrome.STARGATE_COMMAND -> ChamferedCornerShape(6.dp)
        NavChrome.LEFT_RAIL -> RoundedCornerShape(6.dp)
        NavChrome.ORBITAL_HUD, NavChrome.LIQUID_GLASS, NavChrome.FRUTIGER_AERO, NavChrome.MAC_AQUA -> RoundedCornerShape(999.dp)
        NavChrome.PSP_XMB -> RoundedCornerShape(12.dp)
        NavChrome.COMPACT_DOCK -> RoundedCornerShape(pack.cornerMedium)
        NavChrome.BOTTOM_DOCK, NavChrome.M3_EXPRESSIVE -> RoundedCornerShape(pack.cornerLarge)
    }

    val feedShape: Shape = when (pack.navChrome) {
        NavChrome.TOP_PIVOT, NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> RectangleShape
        NavChrome.BOTTOM_TERMINAL, NavChrome.BOTTOM_EDITORIAL, NavChrome.PIP_BOY -> RoundedCornerShape(2.dp)
        NavChrome.STARGATE_COMMAND -> ChamferedCornerShape(6.dp)
        NavChrome.LCARS_SPLIT_FRAME -> RoundedCornerShape(topStart = 16.dp, topEnd = 8.dp, bottomStart = 8.dp, bottomEnd = 8.dp)
        NavChrome.LIQUID_GLASS -> RoundedCornerShape(24.dp)
        NavChrome.FRUTIGER_AERO, NavChrome.MAC_AQUA -> RoundedCornerShape(14.dp)
        NavChrome.PSP_XMB -> RoundedCornerShape(10.dp)
        NavChrome.M3_EXPRESSIVE -> RoundedCornerShape(20.dp)
        else -> RoundedCornerShape(pack.cornerMedium)
    }

    val containerColor = when (pack.navChrome) {
        NavChrome.LCARS_SPLIT_FRAME -> Color.Black.copy(alpha = 0.88f)
        NavChrome.BOTTOM_TERMINAL, NavChrome.PIP_BOY -> cs.background.copy(alpha = 0.92f)
        NavChrome.STARGATE_COMMAND -> cs.surfaceContainerLow.copy(alpha = 0.92f)
        NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> cs.surfaceContainer.copy(alpha = 0.96f)
        NavChrome.LIQUID_GLASS -> cs.surfaceContainerHigh.copy(alpha = 0.76f)
        NavChrome.FRUTIGER_AERO -> cs.surfaceContainerHigh.copy(alpha = 0.84f)
        NavChrome.PSP_XMB -> cs.surfaceContainerLow.copy(alpha = 0.80f)
        NavChrome.MAC_AQUA -> cs.surface.copy(alpha = 0.94f)
        NavChrome.ORBITAL_HUD, NavChrome.M3_EXPRESSIVE -> cs.surfaceContainerHigh.copy(alpha = 0.90f)
        else -> cs.surfaceContainer.copy(alpha = 0.90f)
    }

    val border: BorderStroke = when (pack.navChrome) {
        NavChrome.BOTTOM_TERMINAL, NavChrome.PIP_BOY -> BorderStroke(1.25.dp, if (inputFocused) cs.primary else cs.primary.copy(alpha = 0.65f))
        NavChrome.STARGATE_COMMAND -> BorderStroke(1.25.dp, if (inputFocused) cs.primary else cs.primary.copy(alpha = 0.55f))
        NavChrome.LCARS_SPLIT_FRAME -> BorderStroke(1.5.dp, if (inputFocused) cs.primary else cs.secondary.copy(alpha = 0.7f))
        NavChrome.LIQUID_GLASS -> BorderStroke(1.dp, if (inputFocused) cs.primary else Color.White.copy(alpha = 0.28f))
        NavChrome.FRUTIGER_AERO -> BorderStroke(1.dp, if (inputFocused) cs.primary else Color.White.copy(alpha = 0.42f))
        NavChrome.PSP_XMB -> BorderStroke(1.dp, if (inputFocused) cs.primary else cs.primary.copy(alpha = 0.32f))
        NavChrome.MAC_AQUA -> BorderStroke(1.dp, if (inputFocused) cs.primary else cs.outlineVariant)
        NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> BorderStroke(0.5.dp, Color.Transparent)
        NavChrome.ORBITAL_HUD, NavChrome.M3_EXPRESSIVE -> BorderStroke(1.dp, if (inputFocused) cs.primary else cs.primary.copy(alpha = 0.45f))
        else -> BorderStroke(1.dp, if (inputFocused) cs.primary else cs.outlineVariant.copy(alpha = 0.75f))
    }

    val scope = rememberCoroutineScope()
    val canSend = connState == ConnectionState.CONNECTED && text.isNotBlank()

    fun sendCurrentMessage() {
        if (connState != ConnectionState.CONNECTED) return
        when (val result = dispatchChatOrSlashCommand(host, text, range, scope)) {
            SlashCommandDispatchResult.Ignored -> Unit
            SlashCommandDispatchResult.ChatSent -> {
                slashErrorAnnouncement = ""
                performHaptic(HapticEffect.CONFIRM)
                text = ""
                focusManager.clearFocus()
                onMessageSent()
            }
            is SlashCommandDispatchResult.Status -> {
                slashErrorAnnouncement = ""
                slashStatusAnnouncement = result.message
                performHaptic(HapticEffect.CONFIRM)
                text = ""
                focusManager.clearFocus()
                onMessageSent()
            }
            is SlashCommandDispatchResult.Error -> {
                slashErrorAnnouncement = result.message
                if (result.clearInput) {
                    text = ""
                    focusManager.clearFocus()
                    onMessageSent()
                }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("world_chat_bar"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (liveChatAnnouncement.isNotBlank()) {
            Box(
                modifier = Modifier
                    .size(1.dp)
                    .linkpointPoliteStatus(liveChatAnnouncement)
                    .testTag("world_chat_live_region"),
            )
        }
        if (slashStatusAnnouncement.isNotBlank()) {
            Box(
                modifier = Modifier
                    .size(1.dp)
                    .linkpointPoliteStatus(slashStatusAnnouncement)
                    .testTag("world_chat_slash_status"),
            )
        }
        if (slashErrorAnnouncement.isNotBlank()) {
            Box(
                modifier = Modifier
                    .size(1.dp)
                    .linkpointAssertiveAlert(slashErrorAnnouncement)
                    .testTag("world_chat_slash_error"),
            )
        }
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

        val chatBarModifier = when (pack.navChrome) {
            NavChrome.LIQUID_GLASS -> Modifier
                .fillMaxWidth()
                .themedLiquidGlass(cornerRadius = 999.dp, alpha = 0.80f, refractionStrength = 0.9f)
            NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC -> Modifier
                .fillMaxWidth()
                .bevel3DFrame(raised = true, thickness = 1.5.dp)
            NavChrome.FRUTIGER_AERO -> Modifier
                .fillMaxWidth()
                .frutigerAeroGloss(cornerRadius = 28.dp, tint = cs.surfaceContainerHigh)
            else -> Modifier.fillMaxWidth()
        }

        Surface(
            shape = shape,
            color = if (pack.navChrome == NavChrome.LIQUID_GLASS) Color.Transparent else containerColor,
            contentColor = cs.onSurface,
            border = if (pack.navChrome == NavChrome.LIQUID_GLASS) null else border,
            tonalElevation = if (pack.navChrome == NavChrome.BOTTOM_DOCK || pack.navChrome == NavChrome.ORBITAL_HUD) 4.dp else 0.dp,
            modifier = chatBarModifier,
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
                    text = stringResource(R.string.world_world_chat_bar_local_chat),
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
                    Text(stringResource(R.string.world_world_chat_bar_full_chat), style = MaterialTheme.typography.labelMedium)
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
                    text = stringResource(R.string.world_world_chat_bar_no_nearby_chat_yet),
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
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics(mergeDescendants = true) {},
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
