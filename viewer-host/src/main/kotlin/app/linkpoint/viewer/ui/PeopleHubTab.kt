package app.linkpoint.viewer.ui

import app.linkpoint.viewer.host.R as ViewerHostR
import app.linkpoint.viewer.host.ViewerHostBridge

/** Five unified social sections hosted inside `PeopleHubScreen`. */
enum class PeopleHubTab(@param:androidx.annotation.StringRes val labelRes: Int) {
    FRIENDS(ViewerHostR.string.social_people_hub_tab_friends),
    NEARBY(ViewerHostR.string.social_people_hub_tab_nearby),
    GROUPS(ViewerHostR.string.social_people_hub_tab_groups),
    RECENT(ViewerHostR.string.social_people_hub_tab_recent),
    CONTACTS(ViewerHostR.string.social_people_hub_tab_contacts),
}
