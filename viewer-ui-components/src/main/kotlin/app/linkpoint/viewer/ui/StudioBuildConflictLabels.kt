package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import app.linkpoint.core.scene.StudioBuildConflictResolution
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.viewerStringResource

fun StudioBuildConflictResolution.offlineOutboxLabelRes(): Int = when (this) {
    StudioBuildConflictResolution.PAUSE_ON_CONFLICT ->
        ViewerResourceBridge.stringResByName("offline_build_outbox_conflict_pause", "Pause on conflict")

    StudioBuildConflictResolution.SKIP_CONFLICTS ->
        ViewerResourceBridge.stringResByName("offline_build_outbox_conflict_skip", "Skip conflicts")

    StudioBuildConflictResolution.OVERWRITE_REMOTE ->
        ViewerResourceBridge.stringResByName("offline_build_outbox_conflict_overwrite", "Overwrite remote")
}

@Composable
@ReadOnlyComposable
fun StudioBuildConflictResolution.offlineOutboxLabel(): String = when (this) {
    StudioBuildConflictResolution.PAUSE_ON_CONFLICT ->
        viewerStringResource("offline_build_outbox_conflict_pause", "Pause on conflict")

    StudioBuildConflictResolution.SKIP_CONFLICTS ->
        viewerStringResource("offline_build_outbox_conflict_skip", "Skip conflicts")

    StudioBuildConflictResolution.OVERWRITE_REMOTE ->
        viewerStringResource("offline_build_outbox_conflict_overwrite", "Overwrite remote")
}
