package app.linkpoint.viewer

import app.linkpoint.core.net.ChatType
import app.linkpoint.viewer.data.LslChannelMacro
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.lslChannelMacros
import app.linkpoint.viewer.data.scriptDebugMirrorObjectChat
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.WeakHashMap

/**
 * Reactive state holder for unified Script & LSL Console preferences (object-chat local mirroring
 * and persistent LSL channel macros), extracted from [ViewerHost] to keep the host within its
 * file-size ratchet budget.
 */
class ViewerHostScriptConsolePrefs(
    private val prefs: Prefs,
) {
    /** Whether non-debug object chat (`llOwnerSay`, object `llSay`) is mirrored into local chat. */
    val scriptDebugMirrorObjectChat = MutableStateFlow(prefs.scriptDebugMirrorObjectChat)

    /** Saved one-tap LSL channel command macros persisted across sessions. */
    val lslChannelMacros = MutableStateFlow(prefs.lslChannelMacros)

    fun setScriptDebugMirrorObjectChat(enabled: Boolean) {
        prefs.scriptDebugMirrorObjectChat = enabled
        scriptDebugMirrorObjectChat.value = enabled
    }

    fun addLslChannelMacro(
        label: String,
        channel: Int,
        payload: String,
        chatType: Int = ChatType.NORMAL,
    ): LslChannelMacro? {
        val cleanPayload = payload.trim()
        if (cleanPayload.isEmpty()) return null
        val macro = LslChannelMacro.create(
            label = label,
            channel = channel,
            payload = cleanPayload,
            chatType = chatType,
        )
        val updated = (lslChannelMacros.value + macro).takeLast(LslChannelMacro.MAX_MACROS)
        prefs.lslChannelMacros = updated
        lslChannelMacros.value = updated
        return macro
    }

    fun removeLslChannelMacro(macroId: String) {
        val updated = lslChannelMacros.value.filterNot { it.id == macroId }
        if (updated.size != lslChannelMacros.value.size) {
            prefs.lslChannelMacros = updated
            lslChannelMacros.value = updated
        }
    }
}

private val scriptConsolePrefsByHost = WeakHashMap<ViewerHost, ViewerHostScriptConsolePrefs>()

val ViewerHost.scriptConsolePrefs: ViewerHostScriptConsolePrefs
    get() = synchronized(scriptConsolePrefsByHost) {
        scriptConsolePrefsByHost.getOrPut(this) { ViewerHostScriptConsolePrefs(prefs) }
    }

val ViewerHost.scriptDebugMirrorObjectChat: MutableStateFlow<Boolean>
    get() = scriptConsolePrefs.scriptDebugMirrorObjectChat

val ViewerHost.lslChannelMacros: MutableStateFlow<List<LslChannelMacro>>
    get() = scriptConsolePrefs.lslChannelMacros

fun ViewerHost.setScriptDebugMirrorObjectChat(enabled: Boolean) {
    scriptConsolePrefs.setScriptDebugMirrorObjectChat(enabled)
}

fun ViewerHost.addLslChannelMacro(
    label: String,
    channel: Int,
    payload: String,
    chatType: Int = ChatType.NORMAL,
): LslChannelMacro? = scriptConsolePrefs.addLslChannelMacro(label, channel, payload, chatType)

fun ViewerHost.removeLslChannelMacro(macroId: String) {
    scriptConsolePrefs.removeLslChannelMacro(macroId)
}
