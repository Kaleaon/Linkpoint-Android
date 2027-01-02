package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.voice.setVoiceLiveCaptionsEnabled

@Composable
fun SettingsHudOverlayLayoutPanel(
    host: ViewerHost,
    accentColor: androidx.compose.ui.graphics.Color,
    collapsible: Boolean,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    collapseToggleTestTag: String,
    onEdit2dHudLayout: (() -> Unit)?,
) {
    val hudOverlayLayout by host.hudOverlayLayoutSettings.collectAsStateWithLifecycle()
    val hudToolbarLayout by host.hudToolbarLayoutSettings.collectAsStateWithLifecycle()
    val hudClusterVisibility by host.hudClusterVisibility.collectAsStateWithLifecycle()
    val thumbstickPlacement by host.thumbstickPlacement.collectAsStateWithLifecycle()
    var showToolbarButtonsSheet by remember { mutableStateOf(false) }
    val windowOrientation = Hud2dLayoutOrientation.fromViewport(
        viewportWidthDp = rememberWindowWidthDp().value,
        viewportHeightDp = rememberWindowHeightDp().value,
    )
    var previewOrientation by remember(windowOrientation) { mutableStateOf(windowOrientation) }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHost = LocalSnackbarHostState.current
    ThemedToolPanel(
        title = viewerStringResource("hud_layout_section_title", "HUD Overlays & Padding"),
        subtitle = viewerStringResource(
            "hud_layout_panel_subtitle",
            "Scale %1\$d%% · Padding H %2\$d%% · T %3\$d%% · B %4\$d%%",
            hudOverlayLayout.globalScalePercent,
            hudOverlayLayout.horizontalPaddingPercent,
            hudOverlayLayout.topPaddingPercent,
            hudOverlayLayout.bottomPaddingPercent,
        ),
        accentColor = accentColor,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = Modifier.testTag("settings_hud_overlay_layout_panel"),
    ) {
        HudOverlayLayoutControls(
            settings = hudOverlayLayout,
            onGlobalScaleChange = host::setGlobalHudScale,
            onTopEssentialsScaleChange = host::setHudTopEssentialsScale,
            onMovementPadScaleChange = host::setHudMovementPadScale,
            onActionClusterScaleChange = host::setHudActionClusterScale,
            onChatBarScaleChange = host::setHudChatBarScale,
            onMinimapScaleChange = host::setHudMinimapScale,
            onPerfOverlayScaleChange = host::setHudPerfOverlayScale,
            onDesktopCameraHudScaleChange = host::setHudDesktopCameraHudScale,
            onMacroStripScaleChange = host::setHudMacroStripScale,
            onVoiceCaptionsScaleChange = host::setHudVoiceCaptionsScale,
            onHopItineraryScaleChange = host::setHudHopItineraryScale,
            onSoundRadarScaleChange = host::setHudSoundRadarScale,
            onSideToolbarScaleChange = host::setHudSideToolbarScale,
            onHorizontalPaddingChange = host::setHudHorizontalPadding,
            onTopPaddingChange = host::setHudTopPadding,
            onBottomPaddingChange = host::setHudBottomPadding,
            onSelectPreset = host::applyHudPaddingPreset,
            onOneHandedModeChange = host::setHudOneHandedMode,
            onGridDensityChange = host::setHud2dGridDensity,
            onSnapToGridChange = host::setHud2dSnapToGrid,
            onReset = {
                resetHudOverlayLayoutSettingsWithUndo(host, ctx, scope, snackbarHost)
            },
            onEdit2dLayout = onEdit2dHudLayout,
            onCustomizeToolbarButtons = { showToolbarButtonsSheet = true },
            tagPrefix = "settings_hud_layout",
            showSummary = true,
            visibility = hudClusterVisibility,
            toolbarLayout = hudToolbarLayout,
            thumbstickPlacement = thumbstickPlacement,
            previewOrientation = previewOrientation,
            onPreviewOrientationChange = { previewOrientation = it },
            onTopEssentialsBarVisibleChange = host::setHudTopEssentialsBarVisible,
            onMovementPadVisibleChange = host::setHudMovementPadVisible,
            onActionClusterVisibleChange = host::setHudActionClusterVisible,
            onBottomChatBarVisibleChange = host::setHudBottomChatBarVisible,
            onMiniMapVisibleChange = host::setMiniMapVisible,
            onPerformanceOverlaysVisibleChange = host::setPerformanceOverlaysVisible,
            onInlineCamGfxOverlayVisibleChange = host::setHudInlineCamGfxOverlayVisible,
            onDesktopCameraHudVisibleChange = host::setDesktopCameraHudVisible,
            onMacroStripVisibleChange = host::setHudMacroStripVisible,
            onVoiceCaptionsVisibleChange = host::setVoiceLiveCaptionsEnabled,
            onHopItineraryVisibleChange = host::setHudHopItineraryVisible,
            onSoundRadarVisibleChange = host::setSoundRadarVisible,
            onShowAllClusters = host::showAllHudClusters,
        )
    }
    if (showToolbarButtonsSheet) {
        HudToolbarToyboxSheet(
            host = host,
            onDismiss = { showToolbarButtonsSheet = false },
        )
    }
}
