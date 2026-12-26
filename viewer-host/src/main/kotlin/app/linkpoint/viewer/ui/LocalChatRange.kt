package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey

/** Second Life local chat transmission range modes (`ChatFromViewer` type byte). */
enum class LocalChatRange(
    val chatType: Int,
    val shortLabel: String,
    val placeholder: String,
    private val shortLabelKey: ViewerHostStringKey,
    private val placeholderKey: ViewerHostStringKey,
) {
    SAY(
        chatType = 1,
        shortLabel = "Say",
        placeholder = "Say in local chat…",
        shortLabelKey = ViewerHostStringKey.ENUM_LOCAL_CHAT_RANGE_SAY_SHORT_LABEL,
        placeholderKey = ViewerHostStringKey.ENUM_LOCAL_CHAT_RANGE_SAY_PLACEHOLDER,
    ),
    SHOUT(
        chatType = 2,
        shortLabel = "Shout",
        placeholder = "Shout in local chat…",
        shortLabelKey = ViewerHostStringKey.ENUM_LOCAL_CHAT_RANGE_SHOUT_SHORT_LABEL,
        placeholderKey = ViewerHostStringKey.ENUM_LOCAL_CHAT_RANGE_SHOUT_PLACEHOLDER,
    ),
    WHISPER(
        chatType = 0,
        shortLabel = "Whisper",
        placeholder = "Whisper in local chat…",
        shortLabelKey = ViewerHostStringKey.ENUM_LOCAL_CHAT_RANGE_WHISPER_SHORT_LABEL,
        placeholderKey = ViewerHostStringKey.ENUM_LOCAL_CHAT_RANGE_WHISPER_PLACEHOLDER,
    ),
    ;

    @get:StringRes
    val shortLabelRes: Int
        get() = ViewerHostBridge.stringRes(shortLabelKey)

    @get:StringRes
    val placeholderRes: Int
        get() = ViewerHostBridge.stringRes(placeholderKey)

    fun next(): LocalChatRange = when (this) {
        SAY -> SHOUT
        SHOUT -> WHISPER
        WHISPER -> SAY
    }
}
