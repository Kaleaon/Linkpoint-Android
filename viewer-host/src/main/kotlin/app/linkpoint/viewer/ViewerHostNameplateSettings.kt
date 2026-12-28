package app.linkpoint.viewer

import app.linkpoint.core.scene.AvatarGroupTitleMode
import app.linkpoint.core.scene.AvatarNameplateDefaults
import app.linkpoint.core.scene.AvatarNameplateMode
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.avatarGroupTitleMode
import app.linkpoint.viewer.data.avatarNameplateBriefSeconds
import app.linkpoint.viewer.data.avatarNameplateMode
import app.linkpoint.viewer.data.colorizeContactSetNameplates
import app.linkpoint.viewer.data.highlightFriendsNameplates
import app.linkpoint.viewer.data.showOwnNameplate
import kotlinx.coroutines.flow.MutableStateFlow

internal class ViewerHostNameplateSettingsState(prefs: Prefs) {
    val avatarNameplateMode = MutableStateFlow(prefs.avatarNameplateMode)
    val avatarNameplateBriefSeconds = MutableStateFlow(prefs.avatarNameplateBriefSeconds)
    val avatarGroupTitleMode = MutableStateFlow(prefs.avatarGroupTitleMode)
    val showOwnNameplate = MutableStateFlow(prefs.showOwnNameplate)
    val highlightFriendsNameplates = MutableStateFlow(prefs.highlightFriendsNameplates)
    val colorizeContactSetNameplates = MutableStateFlow(prefs.colorizeContactSetNameplates)
}

val ViewerHost.avatarNameplateMode: MutableStateFlow<AvatarNameplateMode>
    get() = avatarNameplateSettingsState.avatarNameplateMode

val ViewerHost.avatarNameplateBriefSeconds: MutableStateFlow<Int>
    get() = avatarNameplateSettingsState.avatarNameplateBriefSeconds

val ViewerHost.avatarGroupTitleMode: MutableStateFlow<AvatarGroupTitleMode>
    get() = avatarNameplateSettingsState.avatarGroupTitleMode

val ViewerHost.showOwnNameplate: MutableStateFlow<Boolean>
    get() = avatarNameplateSettingsState.showOwnNameplate

val ViewerHost.highlightFriendsNameplates: MutableStateFlow<Boolean>
    get() = avatarNameplateSettingsState.highlightFriendsNameplates

val ViewerHost.colorizeContactSetNameplates: MutableStateFlow<Boolean>
    get() = avatarNameplateSettingsState.colorizeContactSetNameplates

fun ViewerHost.setAvatarNameplateMode(mode: AvatarNameplateMode) {
    prefs.avatarNameplateMode = mode
    avatarNameplateMode.value = mode
    showAvatarNameplates.value = mode.isEnabled
}

internal fun ViewerHost.setShowAvatarNameplatesEnabled(enabled: Boolean) {
    setAvatarNameplateMode(if (enabled) AvatarNameplateMode.ON else AvatarNameplateMode.OFF)
}

fun ViewerHost.setAvatarNameplateBriefSeconds(seconds: Int) {
    val sanitized = AvatarNameplateDefaults.sanitizeBriefSeconds(seconds)
    prefs.avatarNameplateBriefSeconds = sanitized
    avatarNameplateBriefSeconds.value = sanitized
}

fun ViewerHost.setAvatarGroupTitleMode(mode: AvatarGroupTitleMode) {
    prefs.avatarGroupTitleMode = mode
    avatarGroupTitleMode.value = mode
}

fun ViewerHost.setShowOwnNameplate(enabled: Boolean) {
    prefs.showOwnNameplate = enabled
    showOwnNameplate.value = enabled
}

fun ViewerHost.setHighlightFriendsNameplates(enabled: Boolean) {
    prefs.highlightFriendsNameplates = enabled
    highlightFriendsNameplates.value = enabled
}

fun ViewerHost.setColorizeContactSetNameplates(enabled: Boolean) {
    prefs.colorizeContactSetNameplates = enabled
    colorizeContactSetNameplates.value = enabled
}
