package app.linkpoint.viewer

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.data.OfflineOutboxPayload
import app.linkpoint.viewer.data.OfflineOutboxSyncFailureCode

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
