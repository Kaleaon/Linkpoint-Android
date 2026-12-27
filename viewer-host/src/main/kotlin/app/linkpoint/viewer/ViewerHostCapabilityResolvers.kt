package app.linkpoint.viewer

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.StudioPlanRezOutcome
import app.linkpoint.viewer.data.OfflineOutboxPayload
import app.linkpoint.viewer.data.OfflineOutboxSyncFailureCode
import app.linkpoint.viewer.data.StudioBuildSyncGatewayResult

/**
 * Maps a [StudioPlanRezOutcome] to a [StudioBuildSyncGatewayResult], failing closed with
 * [OfflineOutboxSyncFailureCode.BUILD_LINKSET_WARNING] when a completed sync reports unconfirmed
 * or skipped linkset/delink warnings so the queued outbox item is not silently deleted.
 */
fun mapStudioPlanRezOutcomeToGatewayResult(
    outcome: StudioPlanRezOutcome,
): StudioBuildSyncGatewayResult = when (outcome) {
    is StudioPlanRezOutcome.Completed ->
        if (outcome.hasLinksetWarnings) {
            StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.BUILD_LINKSET_WARNING)
        } else {
            StudioBuildSyncGatewayResult.Completed
        }

    is StudioPlanRezOutcome.Blocked ->
        StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.BUILD_PREFLIGHT_BLOCKED)

    is StudioPlanRezOutcome.ConflictDetected ->
        StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.BUILD_CONFLICT_DETECTED)

    is StudioPlanRezOutcome.Interrupted,
    is StudioPlanRezOutcome.Cancelled,
    -> StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.BUILD_SYNC_INTERRUPTED)

    is StudioPlanRezOutcome.Failed ->
        StudioBuildSyncGatewayResult.Failed(OfflineOutboxSyncFailureCode.SYNC_FAILED)
}

/**
 * Validates that the current connected region and parcel match a queued
 * [OfflineOutboxPayload.DeferredStudioBuildSync] target, returning the typed
 * [OfflineOutboxSyncFailureCode] on mismatch or `null` when eligible to rez.
 */
fun validateStudioBuildSyncTarget(
    payload: OfflineOutboxPayload.DeferredStudioBuildSync,
    currentRegionHandle: Long?,
    currentRegionName: String?,
    currentParcelName: String?,
): OfflineOutboxSyncFailureCode? {
    val regionMismatch = when {
        payload.targetRegionHandle != null ->
            currentRegionHandle != payload.targetRegionHandle

        !payload.targetRegionName.isNullOrBlank() ->
            !payload.targetRegionName.equals(currentRegionName, ignoreCase = true)

        else -> false
    }
    if (regionMismatch) {
        return OfflineOutboxSyncFailureCode.BUILD_REGION_MISMATCH
    }
    val targetParcel = payload.targetParcelName?.trim()?.takeIf { it.isNotEmpty() }
    if (targetParcel != null) {
        val activeParcel = currentParcelName?.trim()
        if (!targetParcel.equals(activeParcel, ignoreCase = true)) {
            return OfflineOutboxSyncFailureCode.BUILD_PARCEL_MISMATCH
        }
    }
    return null
}

/**
 * Resolves the mesh fetch capability URL from [caps], preferring `GetMesh2`, then `GetMesh`, and
 * falling back to `ViewerAsset` (matching SL Viewer `llmeshrepository.cpp`).
 */
fun resolveMeshCapability(caps: Map<String, String>): String? = app.linkpoint.core.net.Caps.resolveMeshCapability(caps)

/**
 * Only treat the URI router as connected once the session reaches [ConnectionState.CONNECTED] so
 * group passes, resident passes, and payment requests queue during `CONNECTING` / `RECONNECTING`
 * instead of invoking session requests that require an active connection.
 */
fun isViewerUriRouterConnected(state: ConnectionState): Boolean = state == ConnectionState.CONNECTED
