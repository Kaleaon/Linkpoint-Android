package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.voice.setVoiceLiveCaptionsEnabled

@Composable
internal fun SettingsHudOverlayLayoutPanel(
    host: ViewerHost,
    accentColor: androidx.compose.ui.graphics.Color,
    collapsible: Boolean,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    collapseToggleTestTag: String,
    onEdit2dHudLayout: (() -> Unit)?,
) {
    val hudOverlayLayout by host.hudOverlayLayoutSettings.collectAsStateWithLifecycle()
    val hudClusterVisibility by host.hudClusterVisibility.collectAsStateWithLifecycle()
    val thumbstickPlacement by host.thumbstickPlacement.collectAsStateWithLifecycle()
    val windowSize = LocalWindowInfo.current.containerSize
    val previewOrientation = with(LocalDensity.current) {
        Hud2dLayoutOrientation.fromViewport(
            viewportWidthDp = windowSize.width.toDp().value,
            viewportHeightDp = windowSize.height.toDp().value,
        )
    }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHost = LocalSnackbarHostState.current
    ThemedToolPanel(
        title = stringResource(R.string.hud_layout_section_title),
        subtitle = stringResource(
            R.string.hud_layout_panel_subtitle,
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
            onHorizontalPaddingChange = host::setHudHorizontalPadding,
            onTopPaddingChange = host::setHudTopPadding,
            onBottomPaddingChange = host::setHudBottomPadding,
            onSelectPreset = host::applyHudPaddingPreset,
            onOneHandedModeChange = host::setHudOneHandedMode,
            onReset = {
                resetHudOverlayLayoutSettingsWithUndo(host, ctx, scope, snackbarHost)
            },
            onEdit2dLayout = onEdit2dHudLayout,
            tagPrefix = "settings_hud_layout",
            showSummary = true,
            visibility = hudClusterVisibility,
            thumbstickPlacement = thumbstickPlacement,
            previewOrientation = previewOrientation,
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
}
