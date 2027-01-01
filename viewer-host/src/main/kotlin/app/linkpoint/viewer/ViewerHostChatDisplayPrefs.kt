package app.linkpoint.viewer

import app.linkpoint.viewer.data.ChatColorSource
import app.linkpoint.viewer.data.ChatFontSize
import app.linkpoint.viewer.data.ClockDisplayMode
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.chatFontSize
import app.linkpoint.viewer.data.chatTextColors
import app.linkpoint.viewer.data.clockDisplayMode
import app.linkpoint.viewer.data.resetChatTextColors
import app.linkpoint.viewer.data.setChatTextColor
import app.linkpoint.viewer.data.showChatTimestampSeconds
import app.linkpoint.viewer.data.showChatTimestamps
import app.linkpoint.viewer.data.showGroupChatInLocalChat
import app.linkpoint.viewer.data.showImsInLocalChat
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.WeakHashMap

/**
 * Reactive state holder for independent chat display preferences (font size, timestamps,
 * and per-source chat text colors), extracted from [ViewerHost] to keep the host within its
 * file-size ratchet budget.
 */
class ViewerHostChatDisplayPrefs(
    private val prefs: Prefs,
) {
    /** Independent chat text size preset for transcripts and floating chat overlays. */
    val chatFontSize = MutableStateFlow(prefs.chatFontSize)

    /** Whether chat transcripts display message timestamps (default on). */
    val showChatTimestamps = MutableStateFlow(prefs.showChatTimestamps)

    /** Whether chat timestamps include seconds when timestamps are visible (default off). */
    val showChatTimestampSeconds = MutableStateFlow(prefs.showChatTimestampSeconds)

    /** Active timezone display mode for chat timestamps, inbox rows, and World HUD clock. */
    val clockDisplayMode = MutableStateFlow(prefs.clockDisplayMode)

    /** Whether live 1:1 and conference IMs are mirrored into Local Chat (default off). */
    val showImsInLocalChat = MutableStateFlow(prefs.showImsInLocalChat)

    /** Whether live group chat is mirrored into Local Chat (default off). */
    val showGroupChatInLocalChat = MutableStateFlow(prefs.showGroupChatInLocalChat)

    /** Per-source custom chat text color overrides (`0xFFRRGGBB`); absent entries use theme defaults. */
    val chatTextColors = MutableStateFlow(prefs.chatTextColors)

    fun setChatFontSize(size: ChatFontSize) {
        prefs.chatFontSize = size
        chatFontSize.value = size
    }

    fun setShowChatTimestamps(enabled: Boolean) {
        prefs.showChatTimestamps = enabled
        showChatTimestamps.value = enabled
    }

    fun setShowChatTimestampSeconds(enabled: Boolean) {
        prefs.showChatTimestampSeconds = enabled
        showChatTimestampSeconds.value = enabled
    }

    fun setClockDisplayMode(mode: ClockDisplayMode) {
        prefs.clockDisplayMode = mode
        clockDisplayMode.value = mode
    }

    fun setShowImsInLocalChat(enabled: Boolean) {
        prefs.showImsInLocalChat = enabled
        showImsInLocalChat.value = enabled
    }

    fun setShowGroupChatInLocalChat(enabled: Boolean) {
        prefs.showGroupChatInLocalChat = enabled
        showGroupChatInLocalChat.value = enabled
    }

    fun setChatTextColor(source: ChatColorSource, colorArgb: Long?) {
        prefs.setChatTextColor(source, colorArgb)
        chatTextColors.value = prefs.chatTextColors
    }

    fun resetChatTextColors() {
        prefs.resetChatTextColors()
        chatTextColors.value = emptyMap()
    }

    fun restoreChatTextColors(colors: Map<ChatColorSource, Long>) {
        prefs.resetChatTextColors()
        colors.forEach { (source, colorArgb) ->
            prefs.setChatTextColor(source, colorArgb)
        }
        chatTextColors.value = prefs.chatTextColors
    }
}

private val chatDisplayPrefsByHost = WeakHashMap<ViewerHost, ViewerHostChatDisplayPrefs>()

val ViewerHost.chatDisplayPrefs: ViewerHostChatDisplayPrefs
    get() = synchronized(chatDisplayPrefsByHost) {
        chatDisplayPrefsByHost.getOrPut(this) { ViewerHostChatDisplayPrefs(prefs) }
    }

val ViewerHost.chatFontSize: MutableStateFlow<ChatFontSize>
    get() = chatDisplayPrefs.chatFontSize

val ViewerHost.showChatTimestamps: MutableStateFlow<Boolean>
    get() = chatDisplayPrefs.showChatTimestamps

val ViewerHost.showChatTimestampSeconds: MutableStateFlow<Boolean>
    get() = chatDisplayPrefs.showChatTimestampSeconds

val ViewerHost.clockDisplayMode: MutableStateFlow<ClockDisplayMode>
    get() = chatDisplayPrefs.clockDisplayMode

val ViewerHost.showImsInLocalChat: MutableStateFlow<Boolean>
    get() = chatDisplayPrefs.showImsInLocalChat

val ViewerHost.showGroupChatInLocalChat: MutableStateFlow<Boolean>
    get() = chatDisplayPrefs.showGroupChatInLocalChat

val ViewerHost.chatTextColors: MutableStateFlow<Map<ChatColorSource, Long>>
    get() = chatDisplayPrefs.chatTextColors

fun ViewerHost.setChatFontSize(size: ChatFontSize) {
    chatDisplayPrefs.setChatFontSize(size)
}

fun ViewerHost.setShowChatTimestamps(enabled: Boolean) {
    chatDisplayPrefs.setShowChatTimestamps(enabled)
}

fun ViewerHost.setShowChatTimestampSeconds(enabled: Boolean) {
    chatDisplayPrefs.setShowChatTimestampSeconds(enabled)
}

fun ViewerHost.setClockDisplayMode(mode: ClockDisplayMode) {
    chatDisplayPrefs.setClockDisplayMode(mode)
}

fun ViewerHost.setShowImsInLocalChat(enabled: Boolean) {
    chatDisplayPrefs.setShowImsInLocalChat(enabled)
}

fun ViewerHost.setShowGroupChatInLocalChat(enabled: Boolean) {
    chatDisplayPrefs.setShowGroupChatInLocalChat(enabled)
}

fun ViewerHost.setChatTextColor(source: ChatColorSource, colorArgb: Long?) {
    chatDisplayPrefs.setChatTextColor(source, colorArgb)
}

fun ViewerHost.resetChatTextColors() {
    chatDisplayPrefs.resetChatTextColors()
}

fun ViewerHost.restoreChatTextColors(colors: Map<ChatColorSource, Long>) {
    chatDisplayPrefs.restoreChatTextColors(colors)
}
