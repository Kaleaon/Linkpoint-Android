package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.linkpoint.viewer.host.ViewerResourceBridge

internal enum class GraphicsSettingsTab(val label: String, @param:StringRes val labelRes: Int) {
    GENERAL("General", labelRes = ViewerResourceBridge.stringResByName("enum_graphics_settings_tab_general", "General")),
    MESH_AVATARS("Mesh & Avatars", labelRes = ViewerResourceBridge.stringResByName("enum_graphics_settings_tab_mesh_avatars", "Mesh & Avatars")),
    LIGHTING("Lighting & Shadows", labelRes = ViewerResourceBridge.stringResByName("enum_graphics_settings_tab_lighting", "Lighting & Shadows")),
    HARDWARE("Hardware & XR", labelRes = ViewerResourceBridge.stringResByName("enum_graphics_settings_tab_hardware", "Hardware & XR")),
}

@Stable
internal class GraphicsSettingsState(
    selectedTabState: MutableState<GraphicsSettingsTab>,
    preserveAvatarSettingsState: MutableState<Boolean>,
    showSavePresetDialogState: MutableState<Boolean>,
    newPresetNameState: MutableState<String>,
) {
    var selectedTab by selectedTabState
    var preserveAvatarSettings by preserveAvatarSettingsState
    var showSavePresetDialog by showSavePresetDialogState
    var newPresetName by newPresetNameState
}

@Composable
internal fun rememberGraphicsSettingsState(): GraphicsSettingsState {
    val selectedTabState = rememberSaveable { mutableStateOf(GraphicsSettingsTab.GENERAL) }
    val preserveAvatarSettingsState = rememberSaveable { mutableStateOf(true) }
    val showSavePresetDialogState = remember { mutableStateOf(false) }
    val newPresetNameState = remember { mutableStateOf("") }

    return remember {
        GraphicsSettingsState(
            selectedTabState = selectedTabState,
            preserveAvatarSettingsState = preserveAvatarSettingsState,
            showSavePresetDialogState = showSavePresetDialogState,
            newPresetNameState = newPresetNameState,
        )
    }
}
