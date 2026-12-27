package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.ui.graphics.vector.ImageVector
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.theme.LinkpointIcons

/** Switchable docked supporting pane tabs for Tablets & Foldables. */
enum class SplitCockpitPane(@param:StringRes val labelRes: Int, val icon: ImageVector) {
    CHAT(ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_CHAT), LinkpointIcons.Comms.ChatThread),
    PEOPLE(ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_PEOPLE), Icons.Filled.People),
    INVENTORY(ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_INVENTORY), LinkpointIcons.Inventory.Object),
    MAP(ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_MAP), LinkpointIcons.Nav.WorldMap),
    SEARCH(ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SPLIT_COCKPIT_PANE_SEARCH), LinkpointIcons.Action.Search),
    OUTFITS(ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_OUTFITS), LinkpointIcons.Avatar.Outfit),
    VOICE(ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SPLIT_COCKPIT_PANE_VOICE), Icons.Filled.RecordVoiceOver),
    OBJECTS(ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_OBJECTS), Icons.Filled.ViewInAr),
    PARCEL(ViewerHostBridge.stringRes(ViewerHostStringKey.TAB_PARCEL), Icons.Filled.Landscape),
    SOUND(ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_SPLIT_COCKPIT_PANE_SOUND), LinkpointIcons.Media.VolumeOn),
}
