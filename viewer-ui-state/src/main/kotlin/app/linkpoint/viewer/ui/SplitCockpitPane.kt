package app.linkpoint.viewer.ui

import app.linkpoint.viewer.uistate.R as UiStateR
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.vector.ImageVector
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons

/** Switchable docked supporting pane tabs for Tablets & Foldables. */
enum class SplitCockpitPane(@param:StringRes val labelRes: Int, val icon: ImageVector) {
    CHAT(UiStateR.string.tab_chat, LinkpointIcons.Comms.ChatThread),
    PEOPLE(UiStateR.string.tab_people, LinkpointIcons.Avatar.People),
    INVENTORY(UiStateR.string.tab_inventory, LinkpointIcons.Inventory.Object),
    MAP(UiStateR.string.tab_map, LinkpointIcons.Nav.WorldMap),
    SEARCH(UiStateR.string.shell_split_cockpit_pane_search, LinkpointIcons.Action.Search),
    OUTFITS(UiStateR.string.tab_outfits, LinkpointIcons.Avatar.Outfit),
    VOICE(UiStateR.string.shell_split_cockpit_pane_voice, LinkpointIcons.Comms.VoiceSpeaking),
    OBJECTS(ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_OBJECTS), LinkpointIcons.World.Object3d),
    PARCEL(UiStateR.string.tab_parcel, LinkpointIcons.World.ParcelLandscape),
    SOUND(UiStateR.string.shell_split_cockpit_pane_sound, LinkpointIcons.Media.VolumeOn),
}
