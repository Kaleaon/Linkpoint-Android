package app.linkpoint.viewer.ui

import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey

/** Five unified social sections hosted inside `PeopleHubScreen`. */
enum class PeopleHubTab(@param:androidx.annotation.StringRes val labelRes: Int) {
    FRIENDS(ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PEOPLE_HUB_TAB_FRIENDS)),
    NEARBY(ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PEOPLE_HUB_TAB_NEARBY)),
    GROUPS(ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PEOPLE_HUB_TAB_GROUPS)),
    RECENT(ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PEOPLE_HUB_TAB_RECENT)),
    CONTACTS(ViewerHostBridge.stringRes(ViewerHostStringKey.SOCIAL_PEOPLE_HUB_TAB_CONTACTS)),
}
