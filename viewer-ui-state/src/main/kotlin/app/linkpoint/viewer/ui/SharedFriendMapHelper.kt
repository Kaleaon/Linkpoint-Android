package app.linkpoint.viewer.ui

import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.FriendRights
import java.util.UUID

const val SETTINGS_MATURITY_PANEL_KEY = "settings_account_maturity_panel"

/** True when [friend] is another resident who is online and has granted map location rights. */
fun canLocateFriendOnMap(friend: Friend, selfId: UUID?): Boolean = friend.id != selfId && friend.online == true && (friend.rightsHas and FriendRights.MAP) != 0
