package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.material3.SnackbarHostState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.resetHudToolbarLayoutSettings
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import app.linkpoint.viewer.updateHudToolbarLayoutSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import app.linkpoint.feature.settings.R as FeatureSettingsR

/**
 * Snapshots custom 2D HUD cluster positions, resets them to defaults, and presents an
 * accessibility-aware Undo snackbar that restores the prior cluster positions while
 * preserving scale and padding settings.
 */
fun resetHud2dClusterPositionsWithUndo(
    host: ViewerHost,
    ctx: Context,
    scope: CoroutineScope,
    snackbarHost: SnackbarHostState?,
    orientation: Hud2dLayoutOrientation = Hud2dLayoutOrientation.PORTRAIT,
) {
    val previousPositions = host.hudOverlayLayoutSettings.value.clusterPositionsFor(orientation).toMap()
    if (previousPositions.isEmpty()) return
    host.resetHud2dClusterPositions(orientation)
    if (snackbarHost == null) return
    val orientationLabel = ctx.getString(hud2dOrientationLabelRes(orientation))
    val msg = ctx.getString(ViewerResourceBridge.stringResByName("hud_layout_edit_2d_reset_undo", "Reset %1\$s 2D HUD positions to defaults"), orientationLabel)
    val undoLabel = ctx.getString(ViewerResourceBridge.stringResByName("shell_undo_action", "Undo"))
    scope.launch {
        val _ = showUndoSnackbar(snackbarHost, msg, undoLabel) {
            host.updateHudOverlayLayoutSettings { it.withClusterPositions(previousPositions, orientation) }
        }
    }
}

/**
 * Snapshots all [HudOverlayLayoutSettings] fields, resets them to defaults, and presents an
 * accessibility-aware Undo snackbar that restores the full prior snapshot.
 */
fun resetHudOverlayLayoutSettingsWithUndo(
    host: ViewerHost,
    ctx: Context,
    scope: CoroutineScope,
    snackbarHost: SnackbarHostState?,
) {
    val previousLayout = host.hudOverlayLayoutSettings.value
    if (previousLayout.isDefault) return
    host.resetHudOverlayLayoutSettings()
    if (snackbarHost == null) return
    val msg = ctx.getString(ViewerResourceBridge.stringResByName("hud_layout_reset_undo", "Reset all HUD scales, padding, and portrait & landscape positions to defaults"))
    val undoLabel = ctx.getString(ViewerResourceBridge.stringResByName("shell_undo_action", "Undo"))
    scope.launch {
        val _ = showUndoSnackbar(snackbarHost, msg, undoLabel) {
            host.updateHudOverlayLayoutSettings { previousLayout }
        }
    }
}

/**
 * Snapshots all customized toolbar dock buttons and display modes, resets them to defaults, and
 * presents an accessibility-aware Undo snackbar restoring the prior configuration.
 */
fun resetHudToolbarLayoutSettingsWithUndo(
    host: ViewerHost,
    ctx: Context,
    scope: CoroutineScope,
    snackbarHost: SnackbarHostState?,
) {
    val previousToolbar = host.hudToolbarLayoutSettings.value
    if (previousToolbar.isDefault) return
    host.resetHudToolbarLayoutSettings()
    if (snackbarHost == null) return
    val msg = ctx.getString(FeatureSettingsR.string.hud_toolbar_reset_undo)
    val undoLabel = ctx.getString(ViewerResourceBridge.stringResByName("shell_undo_action", "Undo"))
    scope.launch {
        val _ = showUndoSnackbar(snackbarHost, msg, undoLabel) {
            host.updateHudToolbarLayoutSettings { previousToolbar }
        }
    }
}
