package app.linkpoint.core.scene

/** How [StudioPlanRezCoordinator] handles prims modified remotely on the live region since last sync. */
enum class StudioBuildConflictResolution {
    PAUSE_ON_CONFLICT,
    SKIP_CONFLICTS,
    OVERWRITE_REMOTE,
}

/** How [StudioPlanRezCoordinator] handles prims tracked in the sync manifest that were removed from the `.pfs` project. */
enum class StudioBuildDeletionPolicy {
    UNTRACK_ONLY,
    DELETE_REMOTE,
}

/** High-level execution stage emitted during live streaming/reconciliation of a `.pfs` project. */
enum class StudioPlanRezPhase {
    PREFLIGHT,
    UPLOADING_TEXTURES,
    UPLOADING_MATERIALS,
    REZZING_PRIMS,
    UPDATING_PRIMS,
    LINKING,
}
