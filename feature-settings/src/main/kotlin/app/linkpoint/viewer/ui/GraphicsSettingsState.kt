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
import app.linkpoint.viewer.world.GraphicsPresetApplyScope
import app.linkpoint.feature.settings.R as FeatureSettingsR

internal enum class GraphicsSettingsTab(val label: String, @param:StringRes val labelRes: Int) {
    GENERAL("General", labelRes = ViewerResourceBridge.stringResByName("enum_graphics_settings_tab_general", "General")),
    MESH_AVATARS("Mesh & Avatars", labelRes = FeatureSettingsR.string.enum_graphics_settings_tab_mesh_avatars),
    LIGHTING("Lighting & Shadows", labelRes = FeatureSettingsR.string.enum_graphics_settings_tab_lighting),
    HARDWARE("Hardware & XR", labelRes = ViewerResourceBridge.stringResByName("enum_graphics_settings_tab_hardware", "Hardware & XR")),
}

@Stable
internal class GraphicsSettingsState(
    selectedTabState: MutableState<GraphicsSettingsTab>,
    presetApplyScopeState: MutableState<GraphicsPresetApplyScope>,
    showSavePresetDialogState: MutableState<Boolean>,
    newPresetNameState: MutableState<String>,
    pendingDeletePresetNameState: MutableState<String?>,
) {
    var selectedTab by selectedTabState
    var presetApplyScope by presetApplyScopeState
    var showSavePresetDialog by showSavePresetDialogState
    var newPresetName by newPresetNameState
    var pendingDeletePresetName by pendingDeletePresetNameState
}

@Composable
internal fun rememberGraphicsSettingsState(): GraphicsSettingsState {
    val selectedTabState = rememberSaveable { mutableStateOf(GraphicsSettingsTab.GENERAL) }
    val presetApplyScopeState = rememberSaveable { mutableStateOf(GraphicsPresetApplyScope.WORLD_ONLY) }
    val showSavePresetDialogState = remember { mutableStateOf(false) }
    val newPresetNameState = remember { mutableStateOf("") }
    val pendingDeletePresetNameState = remember { mutableStateOf<String?>(null) }

    return remember {
        GraphicsSettingsState(
            selectedTabState = selectedTabState,
            presetApplyScopeState = presetApplyScopeState,
            showSavePresetDialogState = showSavePresetDialogState,
            newPresetNameState = newPresetNameState,
            pendingDeletePresetNameState = pendingDeletePresetNameState,
        )
    }
}
