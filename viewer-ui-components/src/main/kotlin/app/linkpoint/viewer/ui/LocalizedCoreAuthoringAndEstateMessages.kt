package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import app.linkpoint.core.MaterialAuthoringError
import app.linkpoint.core.MaterialAuthoringIoException
import app.linkpoint.core.MaterialAuthoringValidationException
import app.linkpoint.core.model.PathfindingError
import app.linkpoint.core.model.PathfindingException
import app.linkpoint.core.model.RegionDebugConsoleError
import app.linkpoint.viewer.host.ViewerResourceBridge
private fun MaterialAuthoringError.toSpec(
    itemName: String? = null,
    httpStatus: Int? = null,
    detail: String? = null,
): LocalizedStringSpec {
    val cleanName = itemName?.trim()?.takeIf { it.isNotEmpty() }
    val cleanDetail = detail?.trim()?.takeIf { it.isNotEmpty() }
    return when (this) {
        MaterialAuthoringError.UNRESOLVED_ITEM ->
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("material_editor_error_unresolved_item", "This material link’s target is not loaded yet."))

        MaterialAuthoringError.NOT_A_MATERIAL ->
            if (cleanName != null) {
                LocalizedStringSpec(ViewerResourceBridge.stringResByName("material_editor_error_not_a_material_named", "“%1\$s” is not a PBR material."), listOf(cleanName))
            } else {
                LocalizedStringSpec(ViewerResourceBridge.stringResByName("material_editor_error_not_a_material", "This item is not a PBR material."))
            }

        MaterialAuthoringError.LIBRARY_MATERIAL_READ_ONLY ->
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("material_editor_error_library_read_only", "Library materials are read-only. Use Save As to copy this material to your inventory."))

        MaterialAuthoringError.MATERIAL_IN_TRASH ->
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("material_editor_error_in_trash", "Restore this material from Trash before editing."))

        MaterialAuthoringError.NO_MODIFY_PERMISSION ->
            if (cleanName != null) {
                LocalizedStringSpec(ViewerResourceBridge.stringResByName("material_editor_error_no_modify_named", "You do not have modify permission for “%1\$s”."), listOf(cleanName))
            } else {
                LocalizedStringSpec(ViewerResourceBridge.stringResByName("material_editor_error_no_modify", "You do not have modify permission for this material."))
            }

        MaterialAuthoringError.LIBRARY_FOLDER_READ_ONLY ->
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("material_editor_error_library_folder_read_only", "Cannot create materials inside the Library."))

        MaterialAuthoringError.TRASH_FOLDER_READ_ONLY ->
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("material_editor_error_trash_folder_read_only", "Cannot create materials inside Trash."))

        MaterialAuthoringError.CURRENT_OUTFIT_FOLDER_READ_ONLY ->
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_cannot_create_in_cof", "Cannot create items inside Current Outfit."))

        MaterialAuthoringError.CAPABILITY_UNAVAILABLE ->
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("material_editor_error_capability_unavailable", "This region does not support saving PBR materials."))

        MaterialAuthoringError.UPDATE_REQUEST_HTTP_ERROR ->
            if (httpStatus != null) {
                LocalizedStringSpec(ViewerResourceBridge.stringResByName("material_editor_error_update_request_http_status", "Material update request failed (HTTP %1\$d)."), listOf(httpStatus))
            } else {
                LocalizedStringSpec(ViewerResourceBridge.stringResByName("material_editor_error_update_request_http", "Material update request failed."))
            }

        MaterialAuthoringError.MALFORMED_UPDATE_RESPONSE ->
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("material_editor_error_malformed_response", "The region returned an unexpected response while saving the material."))

        MaterialAuthoringError.UPLOAD_DENIED_BY_REGION ->
            if (cleanDetail != null) {
                LocalizedStringSpec(ViewerResourceBridge.stringResByName("material_editor_error_upload_denied_detail", "Material upload denied by region: %1\$s"), listOf(cleanDetail))
            } else {
                LocalizedStringSpec(ViewerResourceBridge.stringResByName("material_editor_error_upload_denied", "Material upload denied by region."))
            }

        MaterialAuthoringError.UPLOAD_HTTP_ERROR ->
            if (httpStatus != null) {
                LocalizedStringSpec(ViewerResourceBridge.stringResByName("material_editor_error_upload_http_status", "Material upload failed (HTTP %1\$d)."), listOf(httpStatus))
            } else {
                LocalizedStringSpec(ViewerResourceBridge.stringResByName("material_editor_error_upload_http", "Material upload failed."))
            }

        MaterialAuthoringError.SAVE_FAILED_STATE ->
            if (cleanDetail != null) {
                LocalizedStringSpec(ViewerResourceBridge.stringResByName("material_editor_error_save_failed_state_detail", "Material save failed (%1\$s)."), listOf(cleanDetail))
            } else {
                LocalizedStringSpec(ViewerResourceBridge.stringResByName("material_editor_error_save_failed_state", "Material save failed."))
            }

        MaterialAuthoringError.INVALID_ASSET_ID ->
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("material_editor_error_invalid_asset_id", "The region returned an invalid material asset ID."))

        MaterialAuthoringError.CREATE_TIMEOUT ->
            if (cleanName != null) {
                LocalizedStringSpec(ViewerResourceBridge.stringResByName("material_editor_error_create_timeout_named", "Timed out waiting for simulator to create material “%1\$s”. Please try again."), listOf(cleanName))
            } else {
                LocalizedStringSpec(ViewerResourceBridge.stringResByName("material_editor_error_create_timeout", "Timed out waiting for simulator to create material. Please try again."))
            }
    }
}

fun MaterialAuthoringError.formatLocalized(
    context: Context,
    itemName: String? = null,
    httpStatus: Int? = null,
    detail: String? = null,
): String = toSpec(itemName = itemName, httpStatus = httpStatus, detail = detail).resolve(context)

@Composable
fun MaterialAuthoringError.formatLocalized(
    itemName: String? = null,
    httpStatus: Int? = null,
    detail: String? = null,
): String = toSpec(itemName = itemName, httpStatus = httpStatus, detail = detail).resolveComposable()

fun MaterialAuthoringValidationException.formatLocalized(context: Context): String = error.formatLocalized(
    context = context,
    itemName = itemName,
)

@Composable
fun MaterialAuthoringValidationException.formatLocalized(): String = error.formatLocalized(
    itemName = itemName,
)

fun MaterialAuthoringIoException.formatLocalized(context: Context): String = error.formatLocalized(
    context = context,
    itemName = itemName,
    httpStatus = httpStatus,
    detail = detail,
)

@Composable
fun MaterialAuthoringIoException.formatLocalized(): String = error.formatLocalized(
    itemName = itemName,
    httpStatus = httpStatus,
    detail = detail,
)

fun Throwable.formatLocalizedMaterialError(
    context: Context,
    @StringRes fallbackResId: Int = ViewerResourceBridge.stringResByName("material_editor_save_failed", "Could not save material to the region."),
): String = when (this) {
    is MaterialAuthoringValidationException -> formatLocalized(context)
    is MaterialAuthoringIoException -> formatLocalized(context)
    else -> toUserFacingError(context = context, fallbackResId = fallbackResId, logTag = "MaterialEditor")
}

private fun PathfindingError.toSpec(): LocalizedStringSpec = when (this) {
    PathfindingError.UnavailableInRegion ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_estate_pathfinding_error_unavailable_in_region", "Pathfinding is not available in this region."))

    PathfindingError.PermissionDeniedNavMesh ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_estate_pathfinding_error_permission_denied_navmesh", "You do not have permission to modify the region navmesh."))

    PathfindingError.PermissionDeniedTerrain ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_estate_pathfinding_error_permission_denied_terrain", "You do not have permission to modify terrain walkability."))

    is PathfindingError.CapabilityUnavailable ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_estate_pathfinding_error_capability_unavailable", "%1\$s capability is unavailable."), listOf(capabilityName))

    PathfindingError.InvalidLinksetUseType ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_estate_pathfinding_error_invalid_linkset_use_type", "Cannot save an unknown Pathfinding linkset type."))

    is PathfindingError.HttpError ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_estate_pathfinding_error_http", "%1\$s answered HTTP %2\$d."), listOf(capabilityName, statusCode))

    PathfindingError.AgentStateLoadFailed ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_estate_pathfinding_error_agent_state_load_failed", "Failed to load Pathfinding agent state."))

    PathfindingError.NavMeshStatusLoadFailed ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_estate_pathfinding_error_navmesh_status_load_failed", "Failed to load navmesh status."))

    PathfindingError.RefreshFailed ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_estate_pathfinding_error_refresh_failed", "Failed to refresh Pathfinding state."))

    PathfindingError.RebakeFailed ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_estate_pathfinding_error_rebake_failed", "Failed to trigger navmesh rebake."))

    PathfindingError.LinksetUpdateFailed ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_estate_pathfinding_error_linkset_update_failed", "Failed to update Pathfinding linkset properties."))

    PathfindingError.TerrainWalkabilityUpdateFailed ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("settings_estate_pathfinding_error_terrain_walkability_update_failed", "Failed to update terrain walkability."))

    PathfindingError.RlvaEditRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_edit_restricted", "Editing objects is blocked by RLVa restrictions."))

    PathfindingError.RlvaInteractRestricted ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("core_notice_rlva_interact_restricted", "World interaction is blocked by RLVa restrictions."))
}

fun PathfindingError.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun PathfindingError.formatLocalized(): String = toSpec().resolveComposable()

fun PathfindingException.formatLocalized(context: Context): String = error.formatLocalized(context)

@Composable
fun PathfindingException.formatLocalized(): String = error.formatLocalized()

fun Throwable.formatLocalizedPathfindingError(
    context: Context,
    @StringRes fallbackResId: Int,
): String = when (this) {
    is PathfindingException -> formatLocalized(context)
    else -> toUserFacingError(context = context, fallbackResId = fallbackResId, logTag = "Pathfinding")
}

fun resolveBuildStudioPathfindingErrorMessage(
    message: String,
    lastErrorReason: PathfindingError?,
    context: Context,
): String = message.takeIf { it.isNotBlank() }
    ?: lastErrorReason?.formatLocalized(context)
    ?: context.getString(ViewerResourceBridge.stringResByName("settings_estate_pathfinding_linkset_update_failed", "Could not update Pathfinding linkset."))

private fun RegionDebugConsoleError.toSpec(): LocalizedStringSpec = when (this) {
    RegionDebugConsoleError.NotConnected ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("region_debug_console_error_not_connected", "Not connected to a simulator."))

    RegionDebugConsoleError.PermissionDenied ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("region_debug_console_error_permission_denied", "Estate manager or region owner permissions are required."))

    RegionDebugConsoleError.CapabilityUnavailable ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("region_debug_console_error_capability_unavailable", "This region does not support the debug console."))

    is RegionDebugConsoleError.HttpError ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("region_debug_console_error_http", "%1\$s failed (HTTP %2\$d)."), listOf(capabilityName, statusCode))

    is RegionDebugConsoleError.RequestFailed -> {
        val cleanDetail = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanDetail != null) {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("region_debug_console_error_request_failed_detail", "Console request failed: %1\$s"), listOf(cleanDetail))
        } else {
            LocalizedStringSpec(ViewerResourceBridge.stringResByName("region_debug_console_error_request_failed", "Console request failed."))
        }
    }

    RegionDebugConsoleError.Unknown ->
        LocalizedStringSpec(ViewerResourceBridge.stringResByName("region_debug_console_error_unknown", "An unknown console error occurred."))
}

fun RegionDebugConsoleError.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun RegionDebugConsoleError.formatLocalized(): String = toSpec().resolveComposable()
