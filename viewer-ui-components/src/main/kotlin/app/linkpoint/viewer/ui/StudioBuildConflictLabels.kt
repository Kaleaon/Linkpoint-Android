package app.linkpoint.viewer.ui

import app.linkpoint.core.scene.StudioBuildConflictResolution
import app.linkpoint.viewer.host.ViewerResourceBridge

fun StudioBuildConflictResolution.offlineOutboxLabelRes(): Int = when (this) {
    StudioBuildConflictResolution.PAUSE_ON_CONFLICT ->
        ViewerResourceBridge.stringResByName("offline_build_outbox_conflict_pause", "Pause on conflict")

    StudioBuildConflictResolution.SKIP_CONFLICTS ->
        ViewerResourceBridge.stringResByName("offline_build_outbox_conflict_skip", "Skip conflicts")

    StudioBuildConflictResolution.OVERWRITE_REMOTE ->
        ViewerResourceBridge.stringResByName("offline_build_outbox_conflict_overwrite", "Overwrite remote")
}
