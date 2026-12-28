package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge

enum class ProfileTab(@param:StringRes val labelRes: Int) {
    ABOUT(ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_PROFILE_TAB_ABOUT)),
    GROUPS(ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_PROFILE_TAB_GROUPS)),
    PICKS(ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_PROFILE_TAB_PICKS)),
    CLASSIFIEDS(ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_PROFILE_TAB_CLASSIFIEDS)),
    NOTES(ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_PROFILE_TAB_NOTES)),
}
