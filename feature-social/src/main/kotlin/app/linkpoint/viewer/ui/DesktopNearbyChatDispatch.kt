package app.linkpoint.viewer.ui

import android.content.Context
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.world.WorldRenderOptimization
import kotlinx.coroutines.CoroutineScope

/**
 * Routes desktop taskbar quick-chat submissions through [dispatchChatOrSlashCommand] with
 * [LocalChatRange.SAY], preserving [SlashCommandDispatchResult.Ignored] when disconnected and
 * surfacing slash-command validation errors as [SlashCommandDispatchResult.Error] with
 * `clearInput = false`.
 */
fun dispatchDesktopNearbyChat(
    host: ViewerHost,
    raw: String,
    scope: CoroutineScope? = null,
    context: Context? = null,
): SlashCommandDispatchResult {
    if (host.session.state.value != ConnectionState.CONNECTED) {
        return SlashCommandDispatchResult.Ignored
    }
    val result = dispatchChatOrSlashCommand(
        host = host,
        raw = raw,
        range = LocalChatRange.SAY,
        scope = scope,
        context = context,
    )
    return finalizeDesktopNearbyChatResult(
        result = result,
        raw = raw,
        commandLineEnabled = host.chatBarCommandLineEnabled.value,
        context = context,
    )
}

fun dispatchDesktopNearbyChatResult(
    session: ViewerSession,
    raw: String,
    commandLineEnabled: Boolean = true,
    scope: CoroutineScope? = null,
    context: Context? = null,
    onSendChat: (text: String, chatType: Int, channel: Int) -> Unit = { text, chatType, channel ->
        session.sendChat(text = text, chatType = chatType, channel = channel)
    },
    onSetDrawDistance: (Float) -> Float = { WorldRenderOptimization.clampDrawDistance(it) },
): SlashCommandDispatchResult {
    if (session.state.value != ConnectionState.CONNECTED) {
        return SlashCommandDispatchResult.Ignored
    }
    val result = dispatchChatOrSlashCommandResult(
        session = session,
        raw = raw,
        range = LocalChatRange.SAY,
        scope = scope,
        context = context,
        commandLineEnabled = commandLineEnabled,
        onSendChat = onSendChat,
        onSetDrawDistance = onSetDrawDistance,
    )
    return finalizeDesktopNearbyChatResult(
        result = result,
        raw = raw,
        commandLineEnabled = commandLineEnabled,
        context = context,
    )
}

private fun finalizeDesktopNearbyChatResult(
    result: SlashCommandDispatchResult,
    raw: String,
    commandLineEnabled: Boolean,
    context: Context?,
): SlashCommandDispatchResult {
    if (result == SlashCommandDispatchResult.Ignored) {
        val validationError = validateSlashCommandError(
            raw = raw,
            range = LocalChatRange.SAY,
            commandLineEnabled = commandLineEnabled,
            context = context,
        )
        if (validationError != null) {
            return SlashCommandDispatchResult.Error(
                message = validationError,
                clearInput = false,
            )
        }
    }
    return result
}
