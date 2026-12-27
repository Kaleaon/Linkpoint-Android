package app.linkpoint.viewer

import app.linkpoint.viewer.data.ChatFontSize
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.chatFontSize
import app.linkpoint.viewer.data.showChatTimestampSeconds
import app.linkpoint.viewer.data.showChatTimestamps
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.WeakHashMap

/**
 * Reactive state holder for independent chat display preferences (font size and timestamps),
 * extracted from [ViewerHost] to keep the host within its file-size ratchet budget.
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

fun ViewerHost.setChatFontSize(size: ChatFontSize) {
    chatDisplayPrefs.setChatFontSize(size)
}

fun ViewerHost.setShowChatTimestamps(enabled: Boolean) {
    chatDisplayPrefs.setShowChatTimestamps(enabled)
}

fun ViewerHost.setShowChatTimestampSeconds(enabled: Boolean) {
    chatDisplayPrefs.setShowChatTimestampSeconds(enabled)
}
