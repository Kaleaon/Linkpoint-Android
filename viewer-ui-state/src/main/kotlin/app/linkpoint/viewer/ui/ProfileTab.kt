package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey

enum class ProfileTab(@param:StringRes val labelRes: Int) {
    ABOUT(ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PROFILE_TAB_ABOUT)),
    GROUPS(ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PROFILE_TAB_GROUPS)),
    PICKS(ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PROFILE_TAB_PICKS)),
    CLASSIFIEDS(ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PROFILE_TAB_CLASSIFIEDS)),
    NOTES(ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PROFILE_TAB_NOTES)),
}
