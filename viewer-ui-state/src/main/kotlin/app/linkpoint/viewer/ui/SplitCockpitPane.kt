package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.vector.ImageVector
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons

/** Switchable docked supporting pane tabs for Tablets & Foldables. */
enum class SplitCockpitPane(@param:StringRes val labelRes: Int, val icon: ImageVector) {
    CHAT(ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_CHAT), LinkpointIcons.Comms.ChatThread),
    PEOPLE(ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_PEOPLE), LinkpointIcons.Avatar.People),
    INVENTORY(ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_INVENTORY), LinkpointIcons.Inventory.Object),
    MAP(ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_MAP), LinkpointIcons.Nav.WorldMap),
    SEARCH(ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_SPLIT_COCKPIT_PANE_SEARCH), LinkpointIcons.Action.Search),
    OUTFITS(ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_OUTFITS), LinkpointIcons.Avatar.Outfit),
    VOICE(ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_SPLIT_COCKPIT_PANE_VOICE), LinkpointIcons.Comms.VoiceSpeaking),
    OBJECTS(ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_OBJECTS), LinkpointIcons.World.Object3d),
    PARCEL(ViewerResourceBridge.stringRes(ViewerHostStringKey.TAB_PARCEL), LinkpointIcons.World.ParcelLandscape),
    SOUND(ViewerResourceBridge.stringRes(ViewerHostStringKey.SHELL_SPLIT_COCKPIT_PANE_SOUND), LinkpointIcons.Media.VolumeOn),
}
