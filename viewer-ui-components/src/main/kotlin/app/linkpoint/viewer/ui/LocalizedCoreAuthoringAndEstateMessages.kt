package app.linkpoint.viewer.ui

import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import app.linkpoint.core.MaterialAuthoringError
import app.linkpoint.core.MaterialAuthoringIoException
import app.linkpoint.core.MaterialAuthoringValidationException
import app.linkpoint.core.model.PathfindingError
import app.linkpoint.core.model.PathfindingException
import app.linkpoint.core.model.RegionDebugConsoleError
private fun MaterialAuthoringError.toSpec(
    itemName: String? = null,
    httpStatus: Int? = null,
    detail: String? = null,
): LocalizedStringSpec {
    val cleanName = itemName?.trim()?.takeIf { it.isNotEmpty() }
    val cleanDetail = detail?.trim()?.takeIf { it.isNotEmpty() }
    return when (this) {
        MaterialAuthoringError.UNRESOLVED_ITEM ->
            LocalizedStringSpec(UiComponentsR.string.material_editor_error_unresolved_item)

        MaterialAuthoringError.NOT_A_MATERIAL ->
            if (cleanName != null) {
                LocalizedStringSpec(UiComponentsR.string.material_editor_error_not_a_material_named, listOf(cleanName))
            } else {
                LocalizedStringSpec(UiComponentsR.string.material_editor_error_not_a_material)
            }

        MaterialAuthoringError.LIBRARY_MATERIAL_READ_ONLY ->
            LocalizedStringSpec(UiComponentsR.string.material_editor_error_library_read_only)

        MaterialAuthoringError.MATERIAL_IN_TRASH ->
            LocalizedStringSpec(UiComponentsR.string.material_editor_error_in_trash)

        MaterialAuthoringError.NO_MODIFY_PERMISSION ->
            if (cleanName != null) {
                LocalizedStringSpec(UiComponentsR.string.material_editor_error_no_modify_named, listOf(cleanName))
            } else {
                LocalizedStringSpec(UiComponentsR.string.material_editor_error_no_modify)
            }

        MaterialAuthoringError.LIBRARY_FOLDER_READ_ONLY ->
            LocalizedStringSpec(UiComponentsR.string.material_editor_error_library_folder_read_only)

        MaterialAuthoringError.TRASH_FOLDER_READ_ONLY ->
            LocalizedStringSpec(UiComponentsR.string.material_editor_error_trash_folder_read_only)

        MaterialAuthoringError.CURRENT_OUTFIT_FOLDER_READ_ONLY ->
            LocalizedStringSpec(UiComponentsR.string.core_notice_cannot_create_in_cof)

        MaterialAuthoringError.CAPABILITY_UNAVAILABLE ->
            LocalizedStringSpec(UiComponentsR.string.material_editor_error_capability_unavailable)

        MaterialAuthoringError.UPDATE_REQUEST_HTTP_ERROR ->
            if (httpStatus != null) {
                LocalizedStringSpec(UiComponentsR.string.material_editor_error_update_request_http_status, listOf(httpStatus))
            } else {
                LocalizedStringSpec(UiComponentsR.string.material_editor_error_update_request_http)
            }

        MaterialAuthoringError.MALFORMED_UPDATE_RESPONSE ->
            LocalizedStringSpec(UiComponentsR.string.material_editor_error_malformed_response)

        MaterialAuthoringError.UPLOAD_DENIED_BY_REGION ->
            if (cleanDetail != null) {
                LocalizedStringSpec(UiComponentsR.string.material_editor_error_upload_denied_detail, listOf(cleanDetail))
            } else {
                LocalizedStringSpec(UiComponentsR.string.material_editor_error_upload_denied)
            }

        MaterialAuthoringError.UPLOAD_HTTP_ERROR ->
            if (httpStatus != null) {
                LocalizedStringSpec(UiComponentsR.string.material_editor_error_upload_http_status, listOf(httpStatus))
            } else {
                LocalizedStringSpec(UiComponentsR.string.material_editor_error_upload_http)
            }

        MaterialAuthoringError.SAVE_FAILED_STATE ->
            if (cleanDetail != null) {
                LocalizedStringSpec(UiComponentsR.string.material_editor_error_save_failed_state_detail, listOf(cleanDetail))
            } else {
                LocalizedStringSpec(UiComponentsR.string.material_editor_error_save_failed_state)
            }

        MaterialAuthoringError.INVALID_ASSET_ID ->
            LocalizedStringSpec(UiComponentsR.string.material_editor_error_invalid_asset_id)

        MaterialAuthoringError.CREATE_TIMEOUT ->
            if (cleanName != null) {
                LocalizedStringSpec(UiComponentsR.string.material_editor_error_create_timeout_named, listOf(cleanName))
            } else {
                LocalizedStringSpec(UiComponentsR.string.material_editor_error_create_timeout)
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
    @StringRes fallbackResId: Int = UiComponentsR.string.material_editor_save_failed,
): String = when (this) {
    is MaterialAuthoringValidationException -> formatLocalized(context)
    is MaterialAuthoringIoException -> formatLocalized(context)
    else -> toUserFacingError(context = context, fallbackResId = fallbackResId, logTag = "MaterialEditor")
}

private fun PathfindingError.toSpec(): LocalizedStringSpec = when (this) {
    PathfindingError.UnavailableInRegion ->
        LocalizedStringSpec(UiComponentsR.string.settings_estate_pathfinding_error_unavailable_in_region)

    PathfindingError.PermissionDeniedNavMesh ->
        LocalizedStringSpec(UiComponentsR.string.settings_estate_pathfinding_error_permission_denied_navmesh)

    PathfindingError.PermissionDeniedTerrain ->
        LocalizedStringSpec(UiComponentsR.string.settings_estate_pathfinding_error_permission_denied_terrain)

    is PathfindingError.CapabilityUnavailable ->
        LocalizedStringSpec(UiComponentsR.string.settings_estate_pathfinding_error_capability_unavailable, listOf(capabilityName))

    PathfindingError.InvalidLinksetUseType ->
        LocalizedStringSpec(UiComponentsR.string.settings_estate_pathfinding_error_invalid_linkset_use_type)

    is PathfindingError.HttpError ->
        LocalizedStringSpec(UiComponentsR.string.settings_estate_pathfinding_error_http, listOf(capabilityName, statusCode))

    PathfindingError.AgentStateLoadFailed ->
        LocalizedStringSpec(UiComponentsR.string.settings_estate_pathfinding_error_agent_state_load_failed)

    PathfindingError.NavMeshStatusLoadFailed ->
        LocalizedStringSpec(UiComponentsR.string.settings_estate_pathfinding_error_navmesh_status_load_failed)

    PathfindingError.RefreshFailed ->
        LocalizedStringSpec(UiComponentsR.string.settings_estate_pathfinding_error_refresh_failed)

    PathfindingError.RebakeFailed ->
        LocalizedStringSpec(UiComponentsR.string.settings_estate_pathfinding_error_rebake_failed)

    PathfindingError.LinksetUpdateFailed ->
        LocalizedStringSpec(UiComponentsR.string.settings_estate_pathfinding_error_linkset_update_failed)

    PathfindingError.TerrainWalkabilityUpdateFailed ->
        LocalizedStringSpec(UiComponentsR.string.settings_estate_pathfinding_error_terrain_walkability_update_failed)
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
    ?: context.getString(UiComponentsR.string.settings_estate_pathfinding_linkset_update_failed)

private fun RegionDebugConsoleError.toSpec(): LocalizedStringSpec = when (this) {
    RegionDebugConsoleError.NotConnected ->
        LocalizedStringSpec(UiComponentsR.string.region_debug_console_error_not_connected)

    RegionDebugConsoleError.PermissionDenied ->
        LocalizedStringSpec(UiComponentsR.string.region_debug_console_error_permission_denied)

    RegionDebugConsoleError.CapabilityUnavailable ->
        LocalizedStringSpec(UiComponentsR.string.region_debug_console_error_capability_unavailable)

    is RegionDebugConsoleError.HttpError ->
        LocalizedStringSpec(UiComponentsR.string.region_debug_console_error_http, listOf(capabilityName, statusCode))

    is RegionDebugConsoleError.RequestFailed -> {
        val cleanDetail = detail?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanDetail != null) {
            LocalizedStringSpec(UiComponentsR.string.region_debug_console_error_request_failed_detail, listOf(cleanDetail))
        } else {
            LocalizedStringSpec(UiComponentsR.string.region_debug_console_error_request_failed)
        }
    }

    RegionDebugConsoleError.Unknown ->
        LocalizedStringSpec(UiComponentsR.string.region_debug_console_error_unknown)
}

fun RegionDebugConsoleError.formatLocalized(context: Context): String = toSpec().resolve(context)

@Composable
fun RegionDebugConsoleError.formatLocalized(): String = toSpec().resolveComposable()
