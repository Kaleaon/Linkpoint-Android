package app.linkpoint.viewer

import app.linkpoint.core.scene.AvatarGroupTitleMode
import app.linkpoint.core.scene.AvatarNameplateDefaults
import app.linkpoint.core.scene.AvatarNameplateMode
import app.linkpoint.viewer.data.avatarGroupTitleMode
import app.linkpoint.viewer.data.avatarNameplateBriefSeconds
import app.linkpoint.viewer.data.avatarNameplateMode
import app.linkpoint.viewer.data.colorizeContactSetNameplates
import app.linkpoint.viewer.data.highlightFriendsNameplates
import app.linkpoint.viewer.data.showOwnNameplate

fun ViewerHost.setAvatarNameplateMode(mode: AvatarNameplateMode) {
    prefs.avatarNameplateMode = mode
    avatarNameplateMode.value = mode
    showAvatarNameplates.value = mode.isEnabled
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
