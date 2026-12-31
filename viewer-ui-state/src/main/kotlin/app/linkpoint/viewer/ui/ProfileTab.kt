package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.uistate.R as UiStateR

enum class ProfileTab(@param:StringRes val labelRes: Int) {
    ABOUT(UiStateR.string.social_profile_tab_about),
    GROUPS(UiStateR.string.social_profile_tab_groups),
    PICKS(ViewerResourceBridge.stringRes(ViewerHostStringKey.SOCIAL_PROFILE_TAB_PICKS)),
    CLASSIFIEDS(UiStateR.string.social_profile_tab_classifieds),
    NOTES(UiStateR.string.social_profile_tab_notes),
}
