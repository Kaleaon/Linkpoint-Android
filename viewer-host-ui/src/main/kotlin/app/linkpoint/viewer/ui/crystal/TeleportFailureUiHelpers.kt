package app.linkpoint.viewer.ui.crystal

import androidx.annotation.StringRes
import app.linkpoint.core.model.TeleportMessages
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@StringRes
fun teleportFailureReasonResId(reasonCode: String?): Int? = when (reasonCode) {
    TeleportMessages.CODE_NO_HOST -> UiComponentsR.string.teleport_error_no_host
    TeleportMessages.CODE_INVALID_TELEPORT -> UiComponentsR.string.teleport_error_invalid_tport
    TeleportMessages.CODE_LANDMARK_NOT_FOUND -> UiComponentsR.string.teleport_error_landmark_not_found
    TeleportMessages.CODE_REGION_FULL -> UiComponentsR.string.teleport_error_region_full
    TeleportMessages.CODE_PARCEL_FULL -> UiComponentsR.string.teleport_error_parcel_full
    TeleportMessages.CODE_REGION_RESTARTING -> UiComponentsR.string.teleport_error_region_restarting
    TeleportMessages.CODE_ACCESS_DENIED -> UiComponentsR.string.teleport_error_access_denied
    TeleportMessages.CODE_BLOCKED -> UiComponentsR.string.teleport_error_access_denied
    TeleportMessages.CODE_MATURITY_RESTRICTED -> UiComponentsR.string.teleport_error_maturity_restricted
    TeleportMessages.CODE_PAYMENT_INFO_REQUIRED -> UiComponentsR.string.teleport_error_payment_info_required
    TeleportMessages.CODE_IN_PROGRESS -> UiComponentsR.string.teleport_error_in_progress
    TeleportMessages.CODE_CANCELLED -> UiComponentsR.string.teleport_error_cancelled
    TeleportMessages.CODE_NO_RESPONSE -> UiComponentsR.string.teleport_error_no_response
    TeleportMessages.CODE_COULDNT_START -> UiComponentsR.string.teleport_error_couldnt_start
    TeleportMessages.CODE_TOO_MANY_REQUESTS -> UiComponentsR.string.teleport_error_too_many_requests
    TeleportMessages.CODE_NO_HOME -> UiComponentsR.string.teleport_error_no_home
    TeleportMessages.CODE_CANNOT_TELEPORT_SITTING -> UiComponentsR.string.teleport_error_sitting
    else -> null
}
